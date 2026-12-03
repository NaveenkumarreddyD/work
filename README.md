# Validate and deploy to DEV

One manual Jenkins job validates API definitions and deploys enabled APIs to the existing `spire-dev` Konnect control plane.

1. Edit the contract and ownership in `apis/<domain>/<api>/`. Shared defaults live in `components/` and rules in `governance/`.
2. Configure the API under `environments/nonprod/dev/apis/`. Enable its overlay and the shared `target.yaml` when ready. Both example APIs start disabled.
3. Configure a Jenkins Pipeline from SCM using the reviewed, protected branch and root `Jenkinsfile`. Give the job read access to the repository and the DEV Secret Text credential `konnect-cicd-dev-token`. Restrict Build, Replay and job configuration permissions. Use trusted Linux agents with Bash, curl, sha256sum, tar, Python 3.11+, the dependencies in `requirements.lock`, and Gitleaks 8.30.1. The job uses decK 1.70.0 and can download and checksum it on Linux amd64. Install Pipeline Utility Steps, Credentials Binding and Lockable Resources.
4. Run **Build Now**. Jenkins validates all DEV contracts and renders the Kong state. For each enabled API, the initiating developer reviews the redacted diff before any write. A changed plan or a deletion stops deployment. Jenkins skips sync for zero changes and verifies the result.
5. Check the Service and Routes in **Konnect → API Gateway → Control planes → spire-dev**. The Payments configuration-only example creates a disabled Service with a dummy backend. Supply the real owner and team before enabling it.

Each API uses a domain-qualified ownership tag, for example `owner-billing-payments`. Reserve each tag for a single writer and coordinate the control-plane lock with other Jenkins jobs.
