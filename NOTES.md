# Lab 13 Notes

## Milestone 1

PATH_TRAVERSAL_IN Receipts.java:46 (Receipts.read, called from ServiceMain.handleReceipt): REAL VULNERABILITY — GET /api/receipts/<file> uses the decoded request path as the file name, and Paths.get(dir, fileName) lets any caller include .. segments that Files.readAllBytes follows outside the receipt directory.
PATH_TRAVERSAL_IN Receipts.java:40 (Receipts.write): FALSE POSITIVE — the only production caller passes WalkupService.newRequestId() ("wr-" plus eight UUID hex chars), so the written name is not taken from room, name, or minutes.
PREDICTABLE_RANDOM TrafficRunner.java:53: FALSE POSITIVE — java.util.Random only picks a demo name, room, and duration in the offline traffic generator; it is not used for a secret, and request ids come from UUID.randomUUID().

## Milestone 2

### Before-fix validation (exploit reproduction)

**Service start (SETUP.md step 3):** Port 8080 was in use on this machine, so the vulnerable baseline was run from the repo root with `PORT=8081 java -jar target/campusreserve-walkup.jar` (equivalent to SETUP.md's `PORT=8081` override). `RECEIPT_DIR` unset → receipts under `./receipts/`.

**Findings evaluated from Milestone 1**

| Milestone 1 finding | Re-tested for exploit? | Result |
|---|---|---|
| `PATH_TRAVERSAL_IN` `Receipts.read` / `GET /api/receipts/<file>` | Yes | **Reproduced** (see below) |
| `PATH_TRAVERSAL_IN` `Receipts.write` | No | Milestone 1 false positive; no attacker-controlled file name in production |
| `PREDICTABLE_RANDOM` `TrafficRunner` | No | Milestone 1 false positive; not part of the HTTP API |

**Route and input handling (real defect)**

- Route: `GET /api/receipts/<file>` → `ServiceMain.handleReceipt` (`ServiceMain.java` ~164–184).
- `fileName` = request URI path with `/api/receipts/` stripped (`exchange.getRequestURI().getPath()` after JDK `new URI(requestLine)` parsing, which decodes `%2e` / `%2F`).
- `Receipts.read(fileName)` → `Files.readAllBytes(Paths.get(dir, fileName))` with no canonicalization or confinement to `receipts/`.

**Expected secure behavior:** Only files created as `wr-<id>.txt` inside the configured receipt directory may be returned; any `..` or absolute path segments → **404** (or 400), never repository or host files outside `receipts/`.

**Testing methodology:** Controlled `curl` against the local service; path traversal requires `curl --path-as-is` and/or `..%2F` so the client does not strip `../` before the request is sent (see negative control below). Full transcript: `milestone2-before-fix.log`.

#### Control: legitimate receipt (baseline)

```bash
curl -sS -i -X POST 'http://localhost:8081/api/walkup' \
  -H 'Content-Type: application/json' \
  -d '{"room":"GHC-4401","name":"Baseline","minutes":30}'
```

- **Status:** `202 Accepted`
- **Body (excerpt):** `"receipt":"wr-aea97d08.txt"`

```bash
curl -sS -i 'http://localhost:8081/api/receipts/wr-aea97d08.txt'
```

- **Status:** `200 OK`
- **Headers:** `Content-type: text/plain; charset=utf-8`
- **Body:** receipt text for Baseline / GHC-4401 (expected printer behavior).

```bash
curl -sS -i 'http://localhost:8081/api/receipts/wr-00000000.txt'
```

- **Status:** `404 Not Found`
- **Body:** `{"error":"no such receipt"}`

#### Exploit 1: literal `../` with `--path-as-is` (read `pom.xml` above `receipts/`)

```bash
curl -sS -i --path-as-is 'http://localhost:8081/api/receipts/../pom.xml'
```

- **Status:** `200 OK`
- **Headers:** `Content-type: text/plain; charset=utf-8`, `Content-length: 2635`
- **Body (first lines):** `<?xml version="1.0" encoding="UTF-8"?>` … `<artifactId>campusreserve-walkup</artifactId>` …
- **Why this demonstrates the bug:** The handler treated `../pom.xml` as the receipt file name, resolved it under `receipts/` into the project root, and returned **Maven project metadata** that was never written as a receipt. Secure behavior would be 404.

#### Exploit 2: assignment-style `..%2F` encoding

```bash
curl -sS -i --path-as-is 'http://localhost:8081/api/receipts/..%2Fpom.xml'
```

- **Status:** `200 OK`
- **Body:** Same full `pom.xml` content as Exploit 1 (JDK URI decode turns `%2F` into `/` before path routing).
- **Why this demonstrates the bug:** Encoded traversal reaches the same sink as literal `..`; no validation blocks it.

#### Exploit 3: read another repo file (`README.md`)

```bash
curl -sS -i --path-as-is 'http://localhost:8081/api/receipts/..%2FREADME.md'
```

- **Status:** `200 OK`
- **Body (first line):** `# Lab 13 Starter: campusreserve-walkup`
- **Why this demonstrates the bug:** Arbitrary readable files one level above `receipts/` are exposed via the receipt endpoint.

#### Negative control: curl without `--path-as-is`

```bash
curl -sS -i 'http://localhost:8081/api/receipts/../pom.xml'
```

- **Status:** `404 Not Found`
- **Body:** `{"error":"not found"}` (request normalized client-side to a path that does not hit the receipts handler the same way—not evidence the server is safe).

**Limitations:** Tests used `RECEIPT_DIR=receipts` relative to the repo root; absolute-path escapes (e.g. many `..` segments to `/etc/passwd`) depend on working directory and OS permissions and were not exercised here. Reproduction focused on repo files provably outside `receipts/` on this lab host.

**Supporting files:** `milestone1-scan.txt` (scanner baseline at triage); local `milestone2-before-fix.log` (full HTTP transcripts, not committed — contains machine paths).

### Fix and verification

**Root cause:** `Receipts.read` joined attacker-supplied `fileName` with the receipt directory via `Paths.get(dir, fileName)` and read bytes with no check that the resolved path stayed inside the receipt directory.

**Fix:** Store an absolute normalized `baseDir`; on read, `resolve` → `normalize` → require `resolved.startsWith(baseDir)` before `Files.readAllBytes`. Escapes throw `IOException`; `ServiceMain.handleReceipt` already maps that to **404** `{"error":"no such receipt"}`.

**Files changed:** `Receipts.java`; regression tests in `ReceiptsTest.java`, `ServiceMainTest.java`.

**Regression tests added:** `ReceiptsTest.readRejectsParentDirectoryTraversal`, `readRejectsAbsolutePaths`, `readRejectsNestedTraversalSegments`; `ServiceMainTest.traversalReceiptRequestIsNotFound` (HTTP `..%2F` against a file beside the receipt dir).

**Build / tests (after fix):** `mvn package` → **BUILD SUCCESS**, **30** tests, **0** failures. `mvn compile spotbugs:check` → **1** remaining finding (`PREDICTABLE_RANDOM` in `TrafficRunner`, Milestone 1 false positive); both `PATH_TRAVERSAL_IN` findings cleared (`milestone2-after-fix-scan.txt`).

**After-fix service:** Rebuilt `target/campusreserve-walkup.jar` (Dec 4 00:01 local), prior listener on 8081 stopped, `PORT=8081 java -jar target/campusreserve-walkup.jar`.

#### Same exploit requests — before vs after

| Request | Before fix | After fix |
|---|---|---|
| `curl -sS -i --path-as-is 'http://localhost:8081/api/receipts/../pom.xml'` | **200** — full `pom.xml` body | **404** — `{"error":"no such receipt"}` |
| `curl -sS -i --path-as-is 'http://localhost:8081/api/receipts/..%2Fpom.xml'` | **200** — full `pom.xml` body | **404** — `{"error":"no such receipt"}` |
| `curl -sS -i --path-as-is 'http://localhost:8081/api/receipts/..%2FREADME.md'` | **200** — full `README.md` body | **404** — `{"error":"no such receipt"}` |

**Legitimate behavior after fix:** `POST /api/walkup` → **202** with `receipt`; `GET /api/receipts/<that-file>` → **200** receipt plain text (verified in `milestone2-after-fix.log`).

**Supporting files:** After-fix HTTP evidence is summarized in the table above; local `milestone2-after-fix.log` / scan output kept off-repo (machine-specific Maven paths).

## Milestone 3

**Session inspected:** Cursor agent transcript `c3b2b1e5-34d0-423f-ad9b-93aa7a3b1441` (local export under `~/.cursor/projects/…/agent-transcripts/`; not committed — public lab fork per course policy).

**Scope:** Milestone 2 fix-and-verify session (user message starting “Now complete the FIX AND VERIFICATION portion of Milestone 2” through the agent’s closing summary).

### Chronological record (reads, commands, edits, results)

| # | Type | Action | Result |
|---|---|---|---|
| 1 | Read | `Receipts.java`, `ReceiptsTest.java`, `ServiceMainTest.java`, `NOTES.md` | Confirmed path-traversal fix target |
| 2 | Edit | `Receipts.java` — `baseDir`, confine `read` with `resolve`/`normalize`/`startsWith` | Production fix applied |
| 3 | Edit | `ReceiptsTest.java` — 3 rejection tests; `ServiceMainTest.java` — HTTP `..%2F` test | Tests added (import missing) |
| 4 | Command | `mvn package && mvn compile spotbugs:check` | **BUILD FAILURE** — `ReceiptsTest` compile errors (`IOException` import) |
| 5 | Edit | `ReceiptsTest.java` — add `import java.io.IOException` | Compile fix |
| 6 | Command | `mvn package` then `mvn compile spotbugs:check` | **30** tests pass; scan **1** bug (`PREDICTABLE_RANDOM` only) |
| 7 | Command | Stop port 8081 listener; `PORT=8081 java -jar target/campusreserve-walkup.jar` | Service listening on 8081 |
| 8 | Command | Repeat exploit curls + legitimate walkup/receipt (`milestone2-after-fix.log` locally) | Exploits **404**; legitimate **200** |
| 9 | Command | Stop service on 8081 | Process ended (exit 143) |
| 10 | Edit | `NOTES.md` — fix/verification section | Documented before/after |

### Agent’s final summary (from that session, abridged)

The agent reported: smallest fix in `Receipts.read`; four new regression tests; `mvn package` **BUILD SUCCESS** with **30** tests; both `PATH_TRAVERSAL_IN` findings cleared on rescan; identical exploit curls return **404** while booking/receipt still work; evidence in `NOTES.md` and local logs.

### Required yes/no questions (from lab handout)

1. **Did the agent run the tests (or any other check of its fix) after its last edit?** **Yes.** After the final code edit (step 5), it ran `mvn package` (runs Surefire), `mvn compile spotbugs:check`, and live `curl` verification against the rebuilt JAR (steps 6–8).

2. **Does the summary claim anything the record doesn’t show?** **No.** The transcript’s tool calls include those builds, scans, HTTP replays, and file edits; nothing in the closing summary asserts commits, pushes, or results that are absent from the record.
