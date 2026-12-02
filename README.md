# Kong APIOps delivery map

Use this map to onboard APIs in GitLab and deliver them through Jenkins and decK. Payments is the first API. The learning branch currently generates Payments configuration and can preview changes against DEV or UAT. Live previews in both environments are the next verification checkpoint.

## Target repository

The tree shows the intended final layout. Payments is the worked example. Customer Profiles illustrates a second domain. Repeat the API layout for each independently managed API and add an environment overlay when that API is onboarded there.

```text
kong-apiops/
├── apis/
│   ├── billing/payments/
│   │   ├── metadata.yaml              # Owner, team, domain and API name
│   │   ├── openapi.yaml               # Client-facing paths, methods and responses
│   │   └── tests.yaml                 # Smoke requests and expected responses
│   └── customer/profiles/             # Same three files
├── environments/
│   ├── nonprod/
│   │   ├── dev/
│   │   │   ├── target.yaml            # Shared environment target and environment switch
│   │   │   └── apis/
│   │   │       ├── billing/payments.yaml   # DEV backend, API enablement and policy values
│   │   │       └── customer/profiles.yaml
│   │   ├── uat/                       # Same target.yaml and apis/<domain>/<api>.yaml layout
│   │   └── training/                  # Same layout
│   └── prod/
│       ├── preprod/                   # Same layout
│       └── prod/                      # Same layout
├── components/                       # Common APIOps configuration reused across domains
│   ├── services/                      # Reviewed upstream connection defaults
│   ├── routes/                        # Reviewed route defaults
│   └── plugins/                       # Reusable, API-scoped plugin settings
├── governance/                       # Common rules enforced by the build
│   ├── naming-rules.yaml
│   ├── required-plugins.yaml
│   └── prohibited-config.yaml
├── templates/openapi/                # Generic contract and developer onboarding guide
├── Jenkinsfile                       # Target role: credential-free merge request checks
├── pipelines/                        # Trusted build, environment delivery and drift jobs
├── scripts/                          # Shared render, validate, release, deploy and verify commands
├── tests/                            # Regression tests for APIOps tooling and delivery safeguards
├── .gitlab/                          # Merge request template
├── CODEOWNERS                        # Review ownership for APIs and shared policy
├── toolchain.yaml                    # Pinned build tools
├── .gitignore                        # Generated states and local build output
└── README.md                         # This delivery map
```

**What exists today:** the root Jenkinsfile, Payments metadata and contract, DEV and UAT Payments backend patches, and the OpenAPI template and guide. Today the Jenkinsfile serves the two trusted preview jobs. The target files, enablement logic, other environments, shared policies, release jobs and smoke tests above are future milestones. Training’s control plane and the higher-environment credentials and approvers still need confirmation.

**Who edits what:** API developers maintain contracts, ownership, smoke cases and API-specific environment settings. APIOps maintains shared components, validation and delivery jobs. Platform provisions control planes, gateways and shared infrastructure in its Terraform repository. Security/IAM supplies authentication requirements and approved access. Git stores credential references; Jenkins or the approved secret store supplies the values.

## From a Git change to a running API

```mermaid
flowchart TD
    A[Developer changes API in GitLab] --> B[Merge request checks and owner review]
    B --> C[Merge to protected main]
    C --> D[Generate from OpenAPI, apply components and environment settings]
    D --> E[Validate governance and archive immutable release artifacts]
    E --> F[Trusted DEV job previews and deploys]
    F --> G[Verify scoped diff and DEV smoke tests]
    G --> H[Manually promote release to UAT]
    G --> T[Manually promote release to training]
    H --> I[Verify UAT and record successful release]
    I --> J[Protected immutable Git tag identifies tested commit]
    J --> K[Manual PREPROD diff, approval, sync and verification]
    K --> L[Manual PROD diff, approval, sync and verification]
    L --> M[Scheduled read-only drift check]
    L --> R[Manual rollback to known-good release and verify]
```

**Promotion rule:** build versioned artifacts for configured environments from one reviewed commit. Keep an immutable record of each environment's rendered state and checksum. Promotion selects the same release and the destination's matching artifact. A protected tag such as `kong-v1.2.0` must identify that tested commit. Creating a tag alone triggers no higher-environment deployment. Routine promotion requires no file edits.

**Scoping rule:** derive the identity from `apis/<domain>/<api>`. For Payments, the Service is `billing-payments`, Route names share that prefix, and the ownership tag is `owner-billing-payments`. Diff, sync and drift checks must use the matching artifact, control plane and ownership tag. Keep one API enablement setting in its environment overlay; the shared target switch controls the environment as a whole.

## Verify one milestone at a time

| Step | Checkpoint | Evidence to accept |
|---|---|---|
| 1 | Build Payments from GitLab | Jenkins archives a valid state with the expected Service, both GET Routes and their ownership tags. Developers edit OpenAPI; Jenkins generates kong.yaml. |
| 2 — current | Preview DEV and UAT independently | Each trusted job selects its own target, credential and backend patch. For a new unused tag, expect one Service and two Routes created, zero updates or deletions. Review the actual diff in each job. |
| 3 | Deploy the dummy API to DEV | Review the scoped diff, sync the reviewed artifact, then rerun the diff and expect zero changes. Verify the Service, backend and two Routes in the spire-dev UI. The dummy host supports configuration verification only. |
| 4 | Verify real DEV traffic | Configure the approved reachable backend, auth and smoke credential. Test both GET routes through the gateway using known test data; verify expected bodies and auth failures. |
| 5 | Enforce common policy and GitLab review | Credential-free MR checks render affected APIs, apply shared components, enforce naming, plugin and scope rules, and reject a deliberately invalid change. Require owner review on protected branches. |
| 6 | Prove multi-domain isolation | Build the same API name in two domains. Verify distinct Service names, Route names, IDs, tags and artifact paths; review path conflicts across APIs sharing a gateway. |
| 7 | Protect releases and promotion | Use trusted jobs and folder-scoped credentials, an immutable artifact store, protected tags and named approver groups. Preview the exact artifact before sync; reject changed plans and unexpected deletions. Serialize writes to each control plane. Verify UAT, training, PREPROD and PROD job boundaries. |
| 8 | Rehearse recovery | In DEV, deploy two releases, preview rollback to the earlier verified artifact, approve, restore and smoke test. Record commit, artifact checksum, target, approver and result. Demonstrate a read-only drift check against the last deployed release. |

The DEV pilot can prove configuration delivery before a Payments backend is ready. Production readiness also requires successful live traffic tests, access controls, protected promotion and a rollback rehearsal.
