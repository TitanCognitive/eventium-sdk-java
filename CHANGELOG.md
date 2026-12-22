# Changelog

All notable changes to `ai.eventium:eventium-sdk`.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/).

## [Unreleased]

Nothing yet.

The declared version is `0.1.0`. It carried `-SNAPSHOT` until the release-time
de-SNAPSHOT step was applied, because Maven Central's release repository refuses
a SNAPSHOT coordinate by design.

This is **still not on Maven Central**, and the remaining step is not an
engineering one: the release build produces every artifact Central requires and
stops at signing, so what is outstanding is Sonatype credentials and a release
signature. The coordinate no longer tells you that -- this paragraph does.

## [0.1.0] - 2026-11-12

Initial release. **Not published to Maven Central**; the `ai.eventium`
namespace and the `<scm>` destination are outstanding owner decisions. See
the status note in the README.

### Added

- A client for every operation in the published Eventium developer contract,
  with the contract pinned at version `2026-12-09.3` and vendored into the
  artifact so no network call is needed to read it.
- **Both calling styles over one transport**: blocking methods and
  `CompletableFuture` variants, built on `java.net.http.HttpClient` from the
  JDK. There is one request path, so the two styles cannot drift.
- **Zero runtime dependencies.** The only declared dependency is
  `org.junit.jupiter:junit-jupiter` at `test` scope, and a test asserts the
  POM declares nothing outside test scope — a property worth protecting
  rather than a happy accident.
- One typed error over the gateway's three wire dialects — the documented
  `eventium.error.v1` envelope, the flat `{"error": …}` the credential layer
  returns on every 401, and the framework's `{"code": …, "message": …}`.
  `retryable` and `retryableStated` are carried separately, because a 503 is
  returned both for a transient failure and for a permanently closed
  entitlement gate, and retrying on the status number alone is wrong in the
  second case.
- NDJSON chat streaming that reads the payload from `data`, refuses
  out-of-order events, and treats a stream ending without its terminal event
  as an error. A 200 is not a completed turn, and reporting one as a clean
  end is how a truncated answer gets stored as a complete one.
- Bounded retries with full jitter — uniform over `[0, capped exponential]`,
  not `half + jitter`.
- `META-INF/NOTICE` placed in the built jar by the jar plugin, and asserted
  **inside the built artifact** by `PackageMetadataTest` rather than on disk.
  A licence file next to the source is not a licence file in the package.

### Fixed

- **SDK-DEFECT-01.** `Resources.java` resolves the API-keys listing's `keys`
  collection. Before this, `apiKeys().list()` returned an *empty* collection
  from a perfectly successful response, and the suite certified it because the
  fixtures had been written from the implementation instead of from the
  contract. The collection-key set is now **derived from the pinned contract**
  by the test, so the list cannot fall behind the document again, and `keys`
  is **appended** rather than inserted because precedence is observable for a
  response carrying two.

### Notes

- `mvn -q` hides the surefire summary. A run that exits 0 in 14 seconds with
  no count is not evidence of a count; measure without `-q`.
- The live suite is excluded by group and runs only when
  `surefire.excluded.groups` is cleared. It was unreachable for a while
  because that property was not wired through — a suite that cannot be
  selected is indistinguishable from one that passes.
- Consolidated-tree result from the eleven-SDK integration build:
  **212 tests across 9 classes, 0 failures, 0 skipped.**
