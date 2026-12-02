# Onboard an API

1. Ask the backend team for its OpenAPI contract. If they don’t have one, ask for a sample request and response for each operation, then copy the [template](openapi.yaml).
2. Save the contract at `apis/<domain>/<api>/openapi.yaml`. Keep only the methods and paths the backend supports. Give each operation a unique `operationId` and describe its inputs, responses, and authentication.
3. Put the backend host, port, and protocol in the API’s environment file. For example, see the [Payments DEV configuration](../../environments/nonprod/dev/apis/billing/payments.yaml).
4. Run Jenkins and check the routes in the archived `kong.yaml`. Jenkins currently builds Payments. For another API, update the Jenkinsfile to read its contract and environment file.

## Payments example

| Request | Purpose |
|---|---|
| `GET /billing/payments/v1` | List payments |
| `GET /billing/payments/v1/{paymentId}` | Get one payment by ID |

For the lookup, declare `paymentId` as a required path parameter. Follow the [Payments contract](../../apis/billing/payments/openapi.yaml) for a working example.
