# Kong APIOps

This repo delivers OpenAPI changes from GitLab to existing Kong Konnect control planes through Jenkins and decK. The two example APIs are **Billing Payments** and **Customer Profiles**. The checked-in examples start disabled.

## Deploy your first API to DEV

1. Edit the API contract and ownership in `apis/billing/payments/`.
2. Fill in the backend and authentication values in `environments/nonprod/dev/apis/billing/payments.yaml`. Enable that API and the shared DEV `target.yaml` when ready.
3. Open a GitLab merge request. Jenkins scans for secrets, runs the tooling tests and validates the rendered gateway configuration.
4. Merge to protected main after review. The configured Build job packages the commit and starts Deploy-dev for enabled APIs. Check the deployment receipt and zero post-sync diff in Jenkins.

Developers edit the contract to change routes. Jenkins generates Kong configuration and runs the scripts automatically. The Jenkins administrator configures GitLab access, job names, release storage and Konnect credentials once. See the [job setup instructions](docs/DELIVERY.md).

## Where to work

```text
kong-apiops/
├── apis/
│   ├── billing/payments/      # metadata.yaml, openapi.yaml
│   └── customer/profiles/     # same layout
├── environments/
│   ├── nonprod/{dev,uat,training}/
│   └── prod/{preprod,prod}/
│       # Each environment has target.yaml and apis/<domain>/<api>.yaml
├── components/{services,routes,plugins}/
├── governance/
├── Jenkinsfile
├── pipelines/
├── scripts/
├── tests/
├── templates/openapi/
└── docs/DELIVERY.md
```

| Path | Purpose |
|---|---|
| `apis/<domain>/<api>/` | Edit the OpenAPI contract and team metadata. |
| `environments/{nonprod,prod}/<env>/` | One shared target and one values file per API. DEV, UAT and training live under nonprod; PREPROD and PROD live under prod. |
| `components/` | Shared Service, Route and plugin settings used by the renderer. |
| `governance/` | Naming, required plugin and prohibited configuration rules. |
| `Jenkinsfile` | Credential-free merge request validation. |
| `pipelines/` | Trusted preview, packaging, deployment and rollback jobs; target and credential references. |
| `scripts/`, `tests/` | Rendering, validation, release integrity and delivery checks. |
| `templates/openapi/` | Generic onboarding contract and method reference. |

Developers author routes once in OpenAPI. For `apis/billing/payments` the renderer assigns the identity `billing-payments`, generates routes, selects the environment backend and applies the common plugins. The rendered file carries `_info.select_tags: [owner-billing-payments]` and matching entity tags. decK uses that scope for diff, sync and rollback. Git stores source; Jenkins retains rendered packages, checksums and deployment receipts.

## What Jenkins runs

| Action | Entry point |
|---|---|
| Check a merge request | `scripts/check.sh scan` and `scripts/check.sh validate` |
| Preview one API | `scripts/check.sh render` followed by a scoped decK diff |
| Package a reviewed commit or signed tag | `scripts/check.sh package` |
| Deploy or roll back | The environment deployment job invokes `scripts/deploy.sh` to plan, apply and verify |

The four test modules cover configuration policy, package creation, release integrity and deployment. Jenkins runs them together during validation.

## How to promote

Merge the change once in GitLab. Jenkins deploys the reviewed commit to DEV. When ready, tag that commit and run the tagged Build once.

| Open this job | Supply these build numbers and your change ticket |
|---|---|
| Deploy-uat | Successful DEV deployment for the API + tagged Build |
| Deploy-preprod | Successful UAT deployment |
| Deploy-prod | Successful PREPROD deployment |

Review the diff and approve in each destination job. Jenkins reads the API and release identity from retained artifacts. Training follows the same steps as UAT.

## Delivery path

```mermaid
flowchart TD
  MR[GitLab merge request] --> CI[Scan and validate all API contracts]
  CI --> M[Reviewed protected main]
  M --> D[Package and automatically deploy enabled DEV APIs]
  D --> V[Verify zero post-sync diff]
  V --> T[Sign protected release tag on tested commit]
  T --> P[Build immutable tagged package]
  P --> U[Manual UAT approval and deployment]
  P --> TR[Manual training approval and deployment]
  U --> PP[Manual PREPROD deployment with two approvers]
  PP --> PR[Manual PROD deployment with two approvers]
  PR --> RB[Manual rollback to known-good package]
```

The release job verifies that the tagged package contains the same DEV state that passed in DEV. Higher environments use the tagged package, a destination-specific approval and proof of successful predecessor delivery. Environment promotion requires no file edits once provisioned.

**Start here:** Run the [Jenkins setup and delivery walkthrough](docs/DELIVERY.md). To onboard another API, follow the [contract template guide](templates/openapi/README.md). Platform owns gateways, network, control planes and Terraform. APIOps owns API configuration, shared rules, delivery and evidence.
