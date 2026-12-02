# Onboard an API

1. Ask the backend team for its OpenAPI contract. If they don’t have one, ask for a sample request and response for each operation, then copy the [template](openapi.yaml).
2. Save the contract at `apis/<domain>/<api>/openapi.yaml`. Keep only the methods and paths the backend supports. Give each operation a unique `operationId` and describe its inputs, responses, and authentication.
3. Add metadata and smoke examples using the [Payments folder](../../apis/billing/payments) as a reference. Every GET and HEAD needs a successful example with a concrete URL path.
4. Copy the environment values for each of the five destinations. Set the upstream hostname, OIDC audience, role and other approved settings before enabling delivery. See the [DEV values](../../environments/nonprod/dev/apis/billing/payments.yaml).
5. Open a merge request. Jenkins discovers the domain and API, generates routes from OpenAPI, applies shared policies and validates every environment. Follow the [delivery guide](../../docs/DELIVERY.md) for preview and promotion.

## Payments example

| Request | Purpose |
|---|---|
| `GET /billing/payments/v1` | List payments |
| `GET /billing/payments/v1/{paymentId}` | Get one payment by ID |

For the lookup, declare `paymentId` as a required path parameter. Follow the [Payments contract](../../apis/billing/payments/openapi.yaml) for a working example.
