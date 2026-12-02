# Onboard an HTTP API

Use [openapi.yaml](openapi.yaml) as a menu of examples. Start with the backend team's published OpenAPI file when one exists. Otherwise copy the template into `apis/<domain>/<api>/openapi.yaml` and keep the operations the team supports. Jenkins currently builds the Payments path explicitly. Onboarding another API also requires pointing the build at its contract.

## Start from one working request

Ask for a sample request and response, the client-facing and upstream paths, authentication requirements, error responses, and the backend address for each environment. Keep the upstream address in the environment configuration. Never put real tokens or customer data in examples.

1. Set the API title and contract version. Replace every example path and assign each operation a unique, stable `operationId`.
2. For each request, put URL placeholders under `parameters` with `in: path` and `required: true`. Put filters or pagination under `in: query`. For a header such as `Idempotency-Key`, use `in: header` and document the backend's actual retry behavior. Describe a JSON payload under `requestBody.content.application/json`.
3. Copy the response status, media type and shape from the backend examples. A list might return an array or an object with a pagination cursor. For uploads or downloads use the actual media type and, in OpenAPI 3.0, a binary string schema for file content. Leave the body out for HEAD and 204 responses.
4. Replace the example schemas in `components`. A `$ref` reuses one definition across operations in the same contract. For protected APIs, add the actual security scheme and security requirements agreed with IAM. Gateway enforcement is a separate configuration step.
5. Review the generated Kong artifact in Jenkins. Verify each intended method/path, especially after removing examples. Run write-operation tests only against approved test data.

## Choose operations by behavior

| Operation | Example outside Payments | OpenAPI pattern |
|---|---|---|
| List or search | List invoices by status | GET on a collection with query parameters |
| Read one | Get a customer by ID | GET on an item with a path parameter |
| Create | Create a support ticket | POST to a collection with a request body |
| Replace | Replace an editable profile | PUT to an item with its complete editable representation |
| Change fields | Update a shipping address | PATCH to an item with the supported patch media type |
| Remove | Delete a saved draft | DELETE on an item |
| Check metadata | Check whether a document exists | HEAD with status and headers |
| Discover methods | Retrieve supported methods | OPTIONS with an Allow header when supported |
| Perform an action | Submit an order for approval | POST to the backend's action path |
| Start asynchronous work | Queue an export | POST returning 202 if supported; document how the client checks status |

OpenAPI 3.0 also defines TRACE, an HTTP diagnostic method. Only document it for a service that explicitly exposes it. Use the backend's actual verbs, status codes and media types. [OpenAPI 3.0.3 Path Item Object](https://spec.openapis.org/oas/v3.0.3.html#path-item-object) · [HTTP method semantics](https://www.rfc-editor.org/rfc/rfc9110.html#section-9)

## Payments as a worked example

Your learning contract exposes a list and a lookup. To adapt the template, keep the two GET operations, change the collection to `/billing/payments/v1`, and change both the item placeholder and its parameter name to `paymentId`. Replace the record response schema when the Payments team supplies its response. The code in this directory stays outside the Payments build.

Real providers show why CRUD alone is insufficient. Stripe uses POST to create, update, confirm, capture and cancel a PaymentIntent; it creates a refund through a separate POST endpoint. PayPal documents PATCH for updating an order. A refund, cancellation and deletion have different business meanings. Onboard only the operations your provider implements. [Stripe Payment Intents](https://docs.stripe.com/api/payment_intents) · [Stripe refunds](https://docs.stripe.com/api/refunds/create) · [PayPal Orders v2](https://developer.paypal.com/docs/api/orders/v2/)

For a backend that supports retries via an idempotency header, copy this parameter into the relevant POST operation and confirm whether it is required. [Stripe idempotent requests](https://docs.stripe.com/api/idempotent_requests)

```yaml
parameters:
  - name: Idempotency-Key
    in: header
    description: Client-generated key reused when retrying the same request.
    schema: {type: string}
```
