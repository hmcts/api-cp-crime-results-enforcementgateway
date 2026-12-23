# Enforcement Hearing Gateway (API spec)

`api-cp-crime-results-enforcementgateway`

OpenAPI specification for the **CP ↔ Libra/GoB enforcement hearing gateway**. It documents the
contract used by the runtime service
[`service-cp-crime-results-enforcementgateway`](https://github.com/hmcts/service-cp-crime-results-enforcementgateway):

- **Hearing confirmation — `POST /confirmedHearing`:** the `ConfirmedHearing` payload CP sends to Libra (GoB)
  when an enforcement case is allocated to a court hearing, or an allocation is amended. Since CIMD-4531 (feature
  007) the enforcement workflow decides and sends it, and the gateway only forwards it to APIM/Libra.
- **Hearing results (CIMD-4246) — `POST /hearingResulted`:** called by `service-cp-crime-results-enforcementworkflow`
  when an enforcement case defendant offence is resulted. The gateway forwards the `HearingResultedRequest` to
  Libra (via APIM) and returns Libra's `HearingResultedResponse` unchanged.
- **Enforcement notification (CIMD-4530) — `POST /enforcement-notifications`:** called by the results-processing
  Function App; implemented by the enforcement workflow, not by the gateway (internal network only).

**Failure answers (since 0.3.0, CIMD-4531 / CIMD-4635).** On both gateway endpoints a failure is answered with one
status per failure kind, so the workflow can tell a request Libra never got (retry) from one it refused or may have
processed (never resent automatically). These statuses are the gateway's own; Libra's own status and error code are
kept unchanged in `ErrorResponse.details` (`libraStatus`, `errorCode`, `errorDescription`):

| Status | `error` | When |
|---|---|---|
| 400 | `INVALID_PAYLOAD` | The request fails the gateway's own validation; not sent to Libra |
| 422 | `LIBRA_REJECTED` | Libra/APIM answered a 4xx other than 429, or a 3xx (not followed) |
| 502 | `LIBRA_INVALID_RESPONSE` | Libra answered 2xx with an empty, unreadable or incomplete body (`/hearingResulted`) |
| 503 | `LIBRA_NOT_DELIVERED` | Connection refused, connect timeout, unknown host or a failed TLS handshake; or Libra/APIM answered 429 or a 5xx other than 504 |
| 503 | `ENFORCEMENT_DISABLED` | The umbrella enforcement flag (`ENFORCEMENT_ENABLED`) is off; nothing sent |
| 504 | `LIBRA_OUTCOME_UNKNOWN` | No reply in time, the connection broke after sending, or APIM answered 504 |

Before 0.3.0 every Libra failure was one `502 LIBRA_CALL_FAILED`.

The spec is published as a generated artefact (OpenAPI generator) and consumed by the service as a
dependency, following the established `api-cp-crime-*` / `service-cp-crime-*` pairing.

> Owned by the **cp-case-ingestion-and-material** team. Created from the HMCTS template
> [`api-hmcts-crime-template`](https://github.com/hmcts/api-hmcts-crime-template).

> ⚠️ **Draft.** `src/main/resources/openapi/openapi-spec.yml` carries a draft `confirmedHearing`
> contract, which must still be reconciled with Libra's `HearingConfirmedRequest`. The authoritative
> Libra-side endpoint contract is owned by Libra.

### Schemas copied from Libra

The `HearingResultedRequest` … `CtBankDetails` schemas are copied **verbatim** from the Libra Gateway
Hearing Event API, aligned with Libra's **v0.8.0** on 2026-11-18 (CIMD-4251; see the header comment above
`HearingResultedRequest` in the spec). Libra owns them: keep them in sync with Libra and do not edit them
independently. The local amendments, each marked `LOCAL AMENDMENT` inline, must be kept when re-copying (or dropped
once Libra publishes them):

1. `nowsDataRequest` is optional in `HearingResultedRequest` (agreed with GoB; also in v0.8.0).
2. `maxLength` is removed from enum-typed properties: Bean Validation's `@Size` cannot validate an enum
   (HV000030, a 500 on every request). `OpenApiObjectsTest` fails if a re-copy brings one back.
3. `paymentTerms` is optional (CIMD-4251; also in v0.6.0 and v0.8.0).
4. The enum of GoB-used result codes is removed: every CP result code is sent, as agreed with the GoB/Libra team
   (CIMD-4530).
5. `nowsDataItems` is not required in the reply `HearingResultedResponse` (CIMD-4611; as in Libra's v0.6.0).

Everything else in the spec is CP's own: the gateway's endpoints and the statuses it answers, `ErrorResponse`, the
enforcement-notification endpoint, the version and the servers.

## Naming

Follows the HMCTS api-template convention `api-{source}-[case-type]-{business-domain}-{entity}`:
`cp` · `crime` · **`results`** · `enforcementgateway` — placing it in the results /
enforcement-integration domain. Owned by the **cp-case-ingestion-and-material** team.

> Note: `results` is not currently in the documented `business-domain` enumeration in
> `api-hmcts-crime-template` (`caseingestion` · `casematerial` · `caseadmin` · `casehearing` ·
> `schedulingandlisting`); confirm with the API governance owners if strict conformance is required.

## Build

```bash
gradle build      # validates + generates from src/main/resources/openapi/openapi-spec.yml
```

OpenAPI linting runs in CI (`.github/workflows/lint-openapi.yml`); spec evolution rules are in
[`docs/OPENAPI-SPEC-VERSIONING.md`](./docs/OPENAPI-SPEC-VERSIONING.md) and
[`docs/API-VERSIONING-STRATEGY.md`](./docs/API-VERSIONING-STRATEGY.md).

## CI/CD

- `ci-draft.yml` — validate/lint on PRs.
- `ci-released.yml` — on a **published GitHub Release**, publish the versioned spec artefact.
- `code-analysis.yml`, `codeql.yml`, `lint-openapi.yml`, `secrets-scanner.yml`, `auto-merge-dependabot.yml`.

`main` and `team/*` branches are protected and require at least one approving review.

## License

MIT — see [LICENSE](LICENSE).
