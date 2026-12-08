# Kong API deployment to DEV

Developers define APIs in GitLab. Jenkins uses decK to preview and apply approved changes to the `spire-dev` Kong Konnect control plane. The platform team manages shared gateway infrastructure in its own repo.

## Start here

Try **Maximo Payments** before adding your own API. In Jenkins, click **Build with Parameters**, choose **API** in **SCOPE** and enter `maximo-payments` in **SELECTION**, check **PREVIEW_ONLY**, and click **Build**. If the job is new, follow the [one-time setup](#one-time-jenkins-setup) first.

In an empty Payments scope, expect **one enabled Service and two GET Routes**. The demo backend is `payments-demo.invalid:443`. Use this example to verify that the configuration reaches Kong. CCB Profiles is disabled in the example settings.

## Add or update an API

| What you want to change | File to edit |
|---|---|
| Add or update a path or HTTP method | `apis/<domain>/<api>/openapi.yaml` |
| Set the API name, domain, owner, or team | `apis/<domain>/<api>/metadata.yaml` |
| Change the DEV backend, policy settings, or deployment switch | `environments/nonprod/dev/apis/<domain>/<api>.yaml` |

For a new API, create all three files. Match the metadata name and domain to the folder names. Give each OpenAPI operation a stable, unique `operationId`, such as `listWorkOrders`. Review sample values in the Jenkins diff and replace them with your DEV backend and approved policy settings before approving a working API. Values still need to pass configuration validation.

Jenkins derives the Kong Service name and ownership tag from the API folder. For `apis/maximo/payments/`, it uses `maximo-payments` and `owner-maximo-payments`.

## Review and deploy

1. Commit your changes to the GitLab branch configured in Jenkins. Open **Build with Parameters**.
2. Choose **API** and enter API IDs, or choose **DOMAIN** and enter business domain IDs such as `maximo`. Separate multiple IDs with commas. Choose **ALL_ENABLED** and leave **SELECTION** blank to include every enabled DEV API. Jenkins always shows a diff before approval. Use **PREVIEW_ONLY** to finish after reporting the diff without an approval prompt.
3. Jenkins previews the whole selection. Review the API headings, action counts, and changed fields in the approval prompt. Each API links to its redacted `review.json`. If the changes match your intent, click **Apply approved changes** once.
4. Jenkins rechecks all selected plans before the first write. After the build, check the per-API results in Jenkins and confirm the changes under **Konnect → API Gateway → Control planes → spire-dev**.

If a plan changes, start a fresh preview. If an apply fails, Jenkins stops and lists which APIs were applied, failed, or are pending. Preview live state again before retrying.

Both the DEV target and the API settings must have `enabled: true` for an API to be selected. The shared target file also holds the Konnect address, control plane, and Jenkins credential ID. UAT settings are present for future use. This job deploys to DEV.

## How the repo fits together

| Folder | What it contains |
|---|---|
| `apis/` | API contracts and ownership, grouped by business domain |
| `environments/` | The Kong target and per-API settings for each environment |
| `components/` | [Shared Service and Route defaults](components/defaults.patch.yaml) and reusable plugin settings |
| `governance/` | Rules for validation, required plugins, and demo cleanup |
| `pipelines/` and `scripts/` | Jenkins helpers and decK commands |
| `tests/` | Local checks for generated configuration and deployment review |

Jenkins uses decK to generate one Kong state file per API, apply shared defaults and DEV settings, attach plugins, and check the result. It compares each API with live Kong using its ownership tag. Jenkins previews the selected APIs together and asks for one approval for the batch. [Kong APIOps guide](https://developer.konghq.com/deck/apiops/)

## Remove demo Payments from DEV

1. Add `retire: true` to [the DEV Payments settings](environments/nonprod/dev/apis/maximo/payments.yaml). For the cleanup build, keep `enabled: true` and the reserved backend hostname.
2. Run Jenkins with `SCOPE=API, SELECTION=maximo-payments`, review the deletion diff, then click **Delete DEV API** if it matches. The DEV credential needs permission to delete the Service and Routes.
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
| AnsiColor | `ansicolor` |
| Lockable Resources | `lockable-resources` |
| Pipeline: Input Step | `pipeline-input-step` |

On a new or existing job without parameters, click **Build Now** once to register the parameters. With an empty API selection, Jenkins exits before deployment. Refresh the page to see **Build with Parameters**.

Before the first build, check **Pipeline Syntax → Snippet Generator → Sample Step** for `readYaml`. A missing `readYaml` step means Pipeline Utility Steps is unavailable on the controller. [Plugin compatibility](https://plugins.jenkins.io/pipeline-utility-steps/)
