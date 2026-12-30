# configuration-service

Central store of versioned configuration files for Smile Inspector applications. Settings can be defined at three levels — application default, per-account override, per-user override — and the service overlays them into a single **effective configuration** that the app fetches at runtime.

## Documentation

| | |
|---|---|
| **API reference — every endpoint and schema** | Swagger UI on a running instance: `/configurations-docs/public/index.html` (open access) and `/configurations-docs/private/index.html` (authenticated). |

## Prerequisites

- **JDK 21** — Gradle wrapper is bundled, no separate Gradle install needed.
- **Docker** running locally — tests use Testcontainers to spin up PostgreSQL and LocalStack S3.
- Environment variables for the runtime target (set them in a local `.env` or via your shell): `DB_HOST`, `DB_USERNAME`, `DB_PASSWORD`, `DB_NAME`, `S3_BUCKET`, `AWS_REGION`, `USERS_API_URL`, `UPLOAD_SIGNING_SECRET`, and optionally `JIRA_USER_PARAM`, `JIRA_TOKEN_PARAM`, `DENTALMESH_TOKEN_PARAM` (SSM parameter names, defaults under `/services/`), `INSTALLERS_BUCKET` and `APP_INSTALLERS_TABLE` (the desktop installers; without them their endpoints answer 503). Defaults wired into `application-local.yml` cover most of them for a `localhost` dev environment.

## Quick start

```bash
./gradlew run     # run locally on port 8080
./gradlew test    # full test suite (Docker required for Testcontainers)
./gradlew build   # build + tests
```

## Architectural decisions

Engineering rationale for the non-obvious shapes in the service.

1. **JWT signature is not validated inside this service.** API Gateway validates the signature before forwarding the request; the service trusts that boundary and reads claims via `UserSecurityContext`. Trade-off: the service must never be exposed without a gateway in front. Pay-off: no JWKS plumbing, key rotation handling, or cryptographic config inside the service.

2. **Two-step presigned upload, not direct streaming.** AWS API Gateway HTTP API caps request bodies at 10 MB; configurations can be larger. The service hands back a signed `uploadToken` plus a presigned S3 PUT URL on the first call, accepts a "complete" call on the second. File bytes never traverse the gateway or the service; validation runs by streaming the object back from S3 before persisting metadata.

3. **JSON merge depth is capped at `MAX_MERGE_DEPTH = 10`.** Deeper subtrees are replaced wholesale rather than merged. Bounds worst-case latency on adversarial nesting and matches the practical depth observed in production configurations. Constant lives in `EffectiveConfigurationResolver.kt`.

4. **`ConfigurationScope` is a validated `(type, accountUid?, userUid?)` data class.** It was a sealed hierarchy, on the argument that three nullable fields permit invalid combinations. In practice every consumer immediately destructured it back into that same triple — `scope.accountUid` was literally `(this as? Account)?.uid`, and each repository call passed the pair straight through — so the hierarchy bought a compile-time shape that nothing consumed. The invariants it claimed now live in the class's `init`, which rejects a missing uid *and* the extra uid the sealed version only silently discarded. `from(...)` normalizes at the request boundary: a `USER`-scoped row carries both `account_uid` and `user_uid`, and a user scope must expose a null `accountUid` or every scope-filtered query gains an `account_uid = ?` predicate. `ConfigurationScopeTest` pins that. Trade-off: `AccessControlService` now asserts the relevant uid is non-null at runtime instead of receiving it non-null by type.

5. **On-behalf effective view goes through a query parameter, not a separate endpoint.** `GET /v1/configurations/effective/{app}/{cfg}?userUid=X` keeps existing clients (no `userUid` = self) backward-compatible while letting admins look up another user's effective view. Self-view short-circuits without a UMS call; only the on-behalf path pays for the UMS lookup. A separate `/users/{uid}/effective/...` path would have bifurcated the API surface for one optional capability. (The term *impersonation* is intentionally avoided here — it's reserved for a planned future feature where an admin acts under another user's identity via public tokens.)

6. **A unified `ConfigurationsController` instead of per-scope controllers.** Earlier the service had `Default…`/`Account…`/`User…` controllers with stream-body create endpoints. Listing was duplicated three times, role checks were ad-hoc, and the stream endpoints couldn't satisfy the 10 MB gateway cap. Consolidation around one list endpoint (with role-based filtering) and one presigned upload flow cut the controller surface and centralized access control in `AccessControlService`.

7. **Configurations at a fixed version are mutable.** An update at the same `(application, name, scope, version)` replaces the file in place; the version does not auto-bump. Lets admins fix typos and small content errors without forcing a coordinated client upgrade. Trade-off: downstream caches may briefly serve stale content. For genuinely incompatible changes, an admin uploads a new version explicitly.

# License

The source code in this repository is licensed under the GNU General Public License v3.0 only (`GPL-3.0-only`). The full text is in [LICENSE](LICENSE).
