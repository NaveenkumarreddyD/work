# Validate and deploy to DEV

One manual Jenkins job validates API definitions and deploys enabled APIs to the existing `spire-dev` Konnect control plane.

1. Edit the contract and ownership in `apis/<domain>/<api>/`. Shared defaults live in `components/` and rules in `governance/`.
2. Configure the API under `environments/nonprod/dev/apis/`. Enable its overlay and the shared `target.yaml` when ready. The DEV Payments overlay is enabled with the reserved dummy backend. The Profiles overlay is disabled.
3. Configure a Jenkins Pipeline from SCM using the root `Jenkinsfile` from a reviewed, protected GitLab branch containing the changes from `domain-folders-uat`. Give the job read access to the repository and the DEV Secret Text credential `konnect-cicd-dev-token`. Restrict Build, Replay and job configuration permissions. Use trusted Linux agents with Bash, curl, sha256sum and tar. On Linux x86-64 the job downloads missing decK 1.70.0 and Gitleaks 8.30.1 from GitHub and verifies their SHA-256 checksums. Allow the agent to reach GitHub release assets. Jenkins reads YAML and JSON with Pipeline Utility Steps and uses decK to generate, validate, preview and sync the configuration. Complete the Jenkins plugin setup below before the first build.
4. Run **Build Now**. Jenkins validates all DEV contracts and renders the Kong state. For each enabled API, the initiating developer reviews the text diff in the approval prompt and can open the redacted review.json for details. A changed plan or a deletion stops deployment. Jenkins skips sync for zero changes and verifies the result.
5. Check the Service and Routes in **Konnect → API Gateway → Control planes → spire-dev**. The dummy Payments example creates an enabled Service with a dummy backend. Requests that reach the upstream will fail to resolve the reserved hostname. Search for `maximo-payments` under Gateway services and Routes. On the first deployment into an empty Payments scope, expect one disabled Service pointing to `payments-demo.invalid:443` and two GET Routes tagged `owner-maximo-payments`.

Each API uses a domain-qualified ownership tag, for example `owner-maximo-payments`. Reserve each tag for a single writer and coordinate the control-plane lock with other Jenkins jobs.

## Install Jenkins plugins

On the Jenkins controller, open **Manage Jenkins → Plugins → Installed plugins** and check that these plugins are enabled. Install missing plugins from **Available plugins** using versions compatible with your controller. If your team manages Jenkins with a controller image, add the plugin IDs to that image's plugin list and deploy the updated image.

| Plugin | ID | What the DEV job uses |
|---|---|---|
| Pipeline | `workflow-aggregator` | Runs the Jenkinsfile and its stages |
| Git | `git` | Checks out the GitLab branch |
| Pipeline Utility Steps | `pipeline-utility-steps` | Provides `readYaml`, `writeYaml`, `findFiles`, `readJSON`, and `writeJSON` |
| Credentials Binding | `credentials-binding` | Supplies the DEV Konnect token via `withCredentials` |
| Lockable Resources | `lockable-resources` | Serializes deployments to the same control plane via `lock` |
| Pipeline: Input Step | `pipeline-input-step` | Pauses for developer approval via `input` |

After installation, open the DEV job's **Pipeline Syntax → Snippet Generator → Sample Step** and confirm that `readYaml` appears before clicking **Build Now**. If the console reports `No such DSL method 'readYaml'`, check that Pipeline Utility Steps is installed and active. [Plugin compatibility](https://plugins.jenkins.io/pipeline-utility-steps/) · [Pipeline Utility Steps reference](https://www.jenkins.io/doc/pipeline/steps/pipeline-utility-steps/)

## Business domains and environments

| Business domain | API definition | DEV settings | UAT settings |
|---|---|---|---|
| Maximo | `apis/maximo/payments/` | `environments/nonprod/dev/apis/maximo/payments.yaml` | `environments/nonprod/uat/apis/maximo/payments.yaml` |
| CCB | `apis/ccb/profiles/` | `environments/nonprod/dev/apis/ccb/profiles.yaml` | `environments/nonprod/uat/apis/ccb/profiles.yaml` |

Each environment has its own `target.yaml` and complete API settings. UAT is disabled and needs its own reviewed values. The Jenkins job deploys DEV only. Jenkins derives the Service name and ownership tag from the domain and API folder names. Renaming a domain creates a new deployment scope. Review any previously deployed objects separately before retiring them.

The DEV job reads its Konnect address, control plane and Jenkins credential ID from `environments/nonprod/dev/target.yaml`. Jenkins derives the deployment lock from the address and control plane. Keep the token itself in Jenkins Credentials. The DEV target check rejects a different control plane or regional address before binding credentials.

## Remove dummy Payments from DEV

Set `retire: true` in `environments/nonprod/dev/apis/maximo/payments.yaml` and keep `enabled: true` and the reserved hostname `payments-demo.invalid` for the cleanup build. Commit the change and run the DEV job. Review the deletion-only diff and click **Delete DEV API**. Jenkins rechecks the approved diff before syncing the empty Payments scope. The DEV credential must have permission to delete the Service and Routes.

Keep `retire: true` to leave the scope empty, or change the overlay to `enabled: false` and remove `retire` after cleanup. A normal enabled build with the dummy hostname creates the dummy objects again.

The reviewed DEV cleanup allowlist is in `governance/retirement-policy.yaml`. It records the permitted demo backend and Route names. Jenkins derives ownership tags from API folder names.
