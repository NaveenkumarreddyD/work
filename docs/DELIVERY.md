# Jenkins setup and delivery

## Install the jobs

Use Linux agents with Bash, curl, Git/GPG, Python 3.11+, pinned decK and Gitleaks from `toolchain.yaml`. Install Python dependencies in the agent environment with `python3 -m pip install --require-hashes -r requirements.lock`. If decK is absent on a Linux x86-64 agent, the job downloads the pinned release and verifies its SHA-256 digest. Restricted agents can use an approved preinstalled copy. Test agents must permit loopback HTTP. Jenkins needs Pipeline, Git, Credentials Binding, Pipeline Utility Steps, Copy Artifact and Lockable Resources. Configure GitLab branch discovery/build status or a protected-main webhook for your installation.

| Job | Script path | Trigger and responsibility |
|---|---|---|
| Merge request validation | Jenkinsfile | On each MR revision; block merge until secret scan, tests and all environment renders pass. |
| Environment Preview | pipelines/Preview.Jenkinsfile | Manual DEV or UAT diff. Set TARGET_ENV on the job. Existing preview jobs must switch their Script Path to this file. |
| Build Release | pipelines/Build.Jenkinsfile | Protected-main builds package all APIs and dispatch enabled DEV deliveries. Supply RELEASE_TAG manually for a tagged release. |
| Environment Deployment | pipelines/Deploy.Jenkinsfile | Install one job per environment. Set TARGET_ENV outside build parameters. Runs promotion or rollback. |
| Environment Drift | pipelines/Drift.Jenkinsfile | Install per environment with fixed TARGET_ENV, read-only credential and list of deployed APIs in drift_targets. Checks the latest successful deployment receipt. |

Release, preview, deploy and drift jobs must load tooling from an admin-controlled ref. Isolate MR workloads from live credentials, trusted workspaces, signing keyrings and registry storage through Jenkins executor isolation. The Jenkinsfiles use no required node labels. Use restricted job folders and authorize Copy Artifact access only between the producing and consuming jobs. Restrict job configuration, replay and artifact access. Protect main and release tags in GitLab. Replace CODEOWNERS groups and enforce required reviews for changes to pipeline, governance and target settings.

Configure `pipelines/settings.json` in the trusted tooling checkout: company GitLab URL, read-only SCM credential ID, actual Jenkins job paths, per-environment target, smoke gateway allowlist by domain-qualified API ID, approval groups, credential references, and a durable restricted append-only registry directory on shared storage. The registry binds a reference to its Git and package identities. Protect signed annotated `kong-vX.Y.Z` tags against update/deletion and install the permitted public signing keys on release and deployment agents. Retain and back up Jenkins artifacts and receipts through the required rollback window; registry records alone cannot restore artifact bytes.

## Stage names

Use short, Title Case, verb–object stage names consistently across jobs. The MR job shows **Check Out Source → Scan for Secrets → Validate API Contracts**. The release job shows **Validate Release Source → Build Release**. The deployment job shows **Retrieve Release → Verify Release Identity → Verify Promotion History → Preview Changes → Approve Deployment → Deploy and Verify → Record Deployment**. Automatic DEV skips the manual approval and predecessor stages. These are this repository's stage conventions; have your Jenkins administrators map them to internal reporting standards.

## Start with the example APIs

1. Run the merge request job. The test suite starts a temporary loopback backend and calls both example APIs over HTTP. You can also start it manually with `python3 examples/demo_backend.py` and call `GET /billing/payments/v1`, `GET /billing/payments/v1/PAY-123` or `GET /customer/profiles/v1` on localhost:8080. This synthetic upstream is for development tests. Gateway auth, routing and TLS require a separate live test.
2. For a read-only preview, run the DEV job with API_FOLDER set to `apis/billing/payments`. Review the generated state, the owner tag and the redacted plan artifact. Online validation of installed plugins belongs in the deployment plan. Draft settings can contain example hostnames.
3. Before a write, supply the approved HTTPS upstream, TLS trust, actual owner/team, OIDC issuer/audience/role, stable cache salt, quota and client-facing gateway URL. IAM supplies the valid smoke credential. Each environment has separate values. Redis settings are required when distributed counters are selected; the checked-in PREPROD/PROD baseline requires those counters. Confirm these sample policies and licensed plugins with Security and Platform. Confirm training's target before enabling it.
4. Set the environment target and API overlay to enabled only when ready. Bind the scoped Konnect token and the credential `kong-smoke-<env>-<domain>-<api>`. The approved gateway URL in trusted Jenkins settings must match the package exactly. Sync against a placeholder is rejected.
5. Merge the reviewed change to protected main. The trusted build packages the exact commit, renders all five environments and triggers DEV for each enabled API. Review the resulting post-sync diff, positive and negative HTTP checks and successful receipt. A partial sync or failed smoke check fails the job; investigate before retrying or rolling back.

## Promote and roll back

Create a signed annotated release tag on the tested commit and run Build Release with that tag. Example tag format: `kong-v1.2.0`. In the environment deployment job select DEPLOY, API, REF, PACKAGE_BUILD, CHANGE_TICKET and PREVIOUS_BUILD. PREVIOUS_BUILD is the successful predecessor deployment job number. UAT and training require DEV; PREPROD requires UAT; PROD requires PREPROD. Tag creation alone triggers no higher-environment deployment. Approvers review the scoped plan while the control plane is locked. PREPROD and PROD require two distinct approvers. A changed plan requires a new review. Enable deletions only after explicit review and with approved encrypted backup storage and retention configured.

For ROLLBACK use the known-good package, ref and a successful earlier receipt from the same destination. Review its diff, approve and rerun verification. If restoration requires deletions, configure BACKUP_DIR and BACKUP_STORAGE_APPROVED on the protected job. Confirm OIDC, TLS, plugin compatibility and reachability with the platform team; rolling back configuration cannot reverse backend or database changes.

## Evidence for production acceptance

Record a successful real DEV sync, both routes visible in Konnect, a zero post-sync diff and smoke results through the gateway. Rehearse a rejected plan, a successful rollback and drift detection in DEV. Promote the same release through the required environments and retain approval identity, package digest, target and Jenkins build link. Repository tests exercise the commands and gates with test doubles; live Konnect, GitLab protections and Jenkins authorization require organization-specific verification.
