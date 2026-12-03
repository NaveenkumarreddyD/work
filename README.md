# Kong APIOps

GitLab holds the API contracts. Jenkins runs two jobs. decK configures the existing Kong control planes.

| Job | When it runs | What happens |
|---|---|---|
| **Validate API & Deploy DEV** | Main push or Build with Parameters | Validates and packages the commit, then previews each enabled API and requests approval for DEV changes. |
| Same job, with **Create release tag** checked | After successful DEV deployment | Signs and pushes the requested tag, displays it in Jenkins, and publishes the tested package for promotion. |
| **Promote API** | Someone starts it in Jenkins | Select **API**, **release tag**, and **environment**. Review the diff and approve. |

## Change and promote an API

1. Edit the route in the API’s OpenAPI contract, for example `apis/billing/payments/openapi.yaml`. Open a GitLab merge request. Review and merge. Jenkins then validates the merged commit before deploying to DEV.
2. Open the redacted plan linked from **Approve Deployment**. Check the API, environment, release and create/update/delete counts. For a manual DEV run, the developer who started it confirms the changes. For a GitLab-triggered run, a developer with Jenkins Build permission on the DEV job can confirm. DEV requires no change ticket. Jenkins rechecks the diff, syncs and verifies zero remaining changes. An unchanged DEV API gets a verification receipt without a sync or approval prompt. See **dev-summary.json** for each API’s outcome.
3. To release the current protected main, run **Validate API & Deploy DEV → Build with Parameters**. Check **CREATE_RELEASE_TAG** and enter **RELEASE_VERSION**, for example `kong-v1.2.0`. Jenkins deploys to DEV first, then tags the exact successful commit. Find the tag in the build name and log. Leave the checkbox clear for ordinary DEV runs.
4. Start **Promote API**. Choose, for example, **billing-payments**, **kong-v1.2.0**, and **uat**. Review the plan. The authorized approver enters the change ticket at approval.
5. Repeat with the same API and tag for **preprod**, then **prod**. Each promotion starts manually. Training follows DEV independently.

Jenkins finds the package and successful predecessor receipt from the selection. UAT and training require matching DEV state. PREPROD requires UAT and PROD requires PREPROD with the same package. Each higher environment requires one approval from its configured list.

## Where files belong

| Folder | Contents |
|---|---|
| `apis/<domain>/<api>/` | OpenAPI contract and ownership metadata |
| `environments/nonprod/{dev,uat,training}/`, `environments/prod/{preprod,prod}/` | Shared target and per-API backend, authentication, quota and enablement |
| `components/`, `governance/` | Shared Kong configuration and rules |
| `templates/openapi/` | API onboarding examples |
| `pipelines/`, `scripts/`, `tests/` | Trusted promotion workflow, delivery tooling and automated checks |

For first setup, see the [Jenkins delivery guide](docs/DELIVERY.md). Platform owns the gateway infrastructure. API teams own their contracts and API configuration.
