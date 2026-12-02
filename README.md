# Kong APIOps

GitLab holds the API contracts. Jenkins runs two jobs. decK configures the existing Kong control planes.

| Job | When it runs | What happens |
|---|---|---|
| **Validate API & Deploy DEV** | GitLab merge request | Checks the proposed changes in isolation. |
| Same job | Merge to protected main | Validates and packages the commit, then deploys enabled APIs to DEV. |
| Same job | Push a protected signed release tag | Packages the tagged commit for promotion. |
| **Promote API** | Someone starts it in Jenkins | Select **API**, **release tag**, and **environment**. Review the diff and approve. |

## Change and promote an API

1. Edit the route in the API’s OpenAPI contract, for example `apis/billing/payments/openapi.yaml`. Open a GitLab merge request. Review and merge after validation passes.
2. Check the DEV deployment receipt and zero post-deployment diff in Jenkins.
3. Create and push a signed annotated tag such as `kong-v1.2.0` on that DEV commit. Wait for the tag packaging build to finish.
4. Start **Promote API**. Choose, for example, **billing-payments**, **kong-v1.2.0**, and **uat**. Review the plan. The authorized approver enters the change ticket at approval.
5. Repeat with the same API and tag for **preprod**, then **prod**. Each promotion starts manually. Training follows DEV independently.

Jenkins finds the package and successful predecessor receipt from the selection. UAT and training require matching DEV state. PREPROD requires UAT and PROD requires PREPROD with the same package. Both production environments require two distinct approvers.

## First DEV deployment with dummy Payments

For a configuration-only rehearsal, the DEV Payments overlay uses `payments-demo.invalid:443`. No running backend, OIDC values or client token are needed. Fill in the Payments owner and team. Enable deployment in both `environments/nonprod/dev/target.yaml` and `environments/nonprod/dev/apis/billing/payments.yaml`, then merge the reviewed change. Jenkins creates the **disabled** Kong Service `billing-payments` and its two Routes in `spire-dev`. Verify the Service and Routes in Konnect and the zero post-sync diff in Jenkins.

To serve real traffic later, remove `mode: configuration-only`, supply the normal backend and policy variables (see the UAT overlay for the field names), and review the new diff. Other APIs and environments require the normal authentication policy.

## Where files belong

| Folder | Contents |
|---|---|
| `apis/<domain>/<api>/` | OpenAPI contract and ownership metadata |
| `environments/nonprod/{dev,uat,training}/`, `environments/prod/{preprod,prod}/` | Shared target and per-API backend, authentication, quota and enablement |
| `components/`, `governance/` | Shared Kong configuration and rules |
| `templates/openapi/` | API onboarding examples |
| `pipelines/`, `scripts/`, `tests/` | Trusted promotion workflow, delivery tooling and automated checks |

For first setup, see the [Jenkins delivery guide](docs/DELIVERY.md). Platform owns the gateway infrastructure. API teams own their contracts and API configuration.
