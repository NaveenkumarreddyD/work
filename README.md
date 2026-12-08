# Kong APIOps for DEV

Developers define APIs in GitLab. Jenkins uses decK to preview changes in `spire-dev`, waits for approval, and applies the approved changes.

## Add or update an API

| What you want to change | File to edit |
|---|---|
| Add or update a path or HTTP method | `apis/<domain>/<api>/openapi.yaml` |
| Set the API name, domain, owner, or team | `apis/<domain>/<api>/metadata.yaml` |
| Change the DEV backend, policy settings, or deployment switch | `environments/nonprod/dev/apis/<domain>/<api>.yaml` |

For a new API, create all three files. Match the metadata name and domain to the folder names. Give each OpenAPI operation a stable, unique `operationId`, such as `listWorkOrders`. Review sample values in the Jenkins diff and replace them with your DEV backend and approved policy settings before approving a working API. Values still need to pass configuration validation.

Jenkins derives the Kong Service name and ownership tag from the API folder. For `apis/maximo/payments/`, it uses `maximo-payments` and `owner-maximo-payments`.

## How Jenkins builds the Kong configuration

Jenkins reads the API's OpenAPI and DEV settings, then follows Kong's decK flow:

1. `deck file openapi2kong` generates the Service and Routes.
2. `deck file patch` applies [shared defaults](components/defaults.patch.yaml) and the selected API's DEV values.
3. `deck file add-plugins` attaches the applicable API plugins, and `deck file add-tags` applies the API ownership tag.
4. `deck file lint` applies the [gateway rules](governance/gateway-rules.yaml), and `deck file validate` checks the finished `state.yaml`.

The Jenkins Groovy code discovers APIs, supplies the command inputs, and checks the repo's deployment scope and policy before preview. Each API gets its own state file and approval. The platform team manages shared infrastructure separately. [Kong APIOps guide](https://developer.konghq.com/deck/apiops/) · [KongAir staging workflow](https://github.com/Kong/KongAir/blob/main/.github/workflows/stage-changes-for-kong.yaml)

## Shared Kong configuration

```text
components/
├── defaults.patch.yaml   # Shared Service and Route settings
└── plugins/              # Reusable API plugin configuration
governance/
├── gateway-rules.yaml    # Native decK lint rules
├── naming-rules.yaml     # API and Route naming rules
├── prohibited-config.yaml
├── required-plugins.yaml # Selects API plugins by tier
└── retirement-policy.yaml
```

Keep API-owned reusable plugins in `components/plugins/` and shared checks in `governance/`. The pipeline prepares plugin input for `deck file add-plugins` from those files and the selected API's environment values. Platform-owned global plugins belong in the platform team's repository.

## Preview and deploy

1. Commit your changes to the GitLab branch configured in Jenkins. Open **Build with Parameters**.
2. In **APIS**, enter one API ID or a comma-separated list, such as `maximo-payments,ccb-profiles`. Use `ALL` for a shared change or to inspect every enabled API. Check **PREVIEW_ONLY** to review live differences without deploying.
3. Jenkins previews the whole selection. Review the API headings, action counts, and changed fields in the approval prompt. Each API links to its redacted `review.json`. If the changes match your intent, click **Apply approved changes** once.
4. Jenkins rechecks all selected plans before the first write. After the build, check the per-API results in Jenkins and confirm the changes under **Konnect → API Gateway → Control planes → spire-dev**.

If a plan changes, start a fresh preview. If an apply fails, Jenkins stops and lists which APIs were applied, failed, or are pending. Preview live state again before retrying.

Both the DEV target and the API settings must have `enabled: true` for an API to be selected. The shared target file also holds the Konnect address, control plane, and Jenkins credential ID. UAT settings are present for future use. This job deploys to DEV.

### Try the Payments example

**Maximo Payments** is enabled for DEV. In an empty scope, expect one enabled Service pointing to `payments-demo.invalid:443` and two GET Routes for `/maximo/payments/v1` and `/maximo/payments/v1/{paymentId}`. The reserved hostname cannot resolve, so use this example to verify configuration deployment in Konnect. **CCB Profiles** is disabled for deployment.

## Remove demo Payments from DEV

1. Add `retire: true` to [the DEV Payments settings](environments/nonprod/dev/apis/maximo/payments.yaml). For the cleanup build, keep `enabled: true` and the reserved backend hostname.
2. Run Jenkins with `APIS=maximo-payments`, review the deletion diff, then click **Delete DEV API** if it matches. The DEV credential needs permission to delete the Service and Routes.
3. After cleanup, set `enabled: false` and remove `retire` to skip the example on future runs.

[The shared retirement policy](governance/retirement-policy.yaml) lists the approved demo scope under `dev`. Normal deployment blocks deletions. Setting `enabled: false` skips an API and leaves its existing Kong objects in place.

## One-time Jenkins setup

1. Create a **Pipeline** job using **Pipeline script from SCM → Git**. Enter your GitLab repository URL, checkout credential, and reviewed branch, such as `*/feature/dev-konnect`. Set **Script Path** to `Jenkinsfile` and leave the job manually triggered.
2. Make the DEV Konnect token available as a Jenkins **Secret text** credential. Its ID must match `credential_id` in [the DEV target file](environments/nonprod/dev/target.yaml). Restrict job configuration and Replay to maintainers.
3. Use a trusted Linux x86-64 agent with Git, Bash, curl, tar, and sha256sum. The job downloads missing pinned decK and Gitleaks binaries from GitHub and checks their SHA-256 checksums.

Under **Manage Jenkins → Plugins**, install or enable the required plugins using versions compatible with your controller. If you manage Jenkins through a controller image, add the plugin IDs to its plugin list.

| Plugin | ID |
|---|---|
| Pipeline | `workflow-aggregator` |
| Git | `git` |
| Pipeline Utility Steps | `pipeline-utility-steps` |
| Credentials Binding | `credentials-binding` |
| Lockable Resources | `lockable-resources` |
| Pipeline: Input Step | `pipeline-input-step` |

On a new or existing job without parameters, click **Build Now** once to register the parameters. With an empty API selection, Jenkins exits before deployment. Refresh the page to see **Build with Parameters**.

Before the first build, check **Pipeline Syntax → Snippet Generator → Sample Step** for `readYaml`. A missing `readYaml` step means Pipeline Utility Steps is unavailable on the controller. [Plugin compatibility](https://plugins.jenkins.io/pipeline-utility-steps/)
