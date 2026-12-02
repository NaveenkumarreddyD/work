# Kong APIOps

This repo delivers OpenAPI changes from GitLab to existing Kong Konnect control planes through Jenkins and decK. The two example APIs are **Billing Payments** and **Customer Profiles**. All live deployments start disabled.

## Where to work

```text
kong-apiops/
├── apis/
│   ├── billing/payments/      # metadata.yaml, openapi.yaml, tests.yaml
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
├── examples/
├── templates/openapi/
└── docs/DELIVERY.md
```

| Path | Purpose |
|---|---|
| `apis/<domain>/<api>/` | Edit the OpenAPI contract, team metadata and smoke cases together. |
| `environments/{nonprod,prod}/<env>/` | One shared target and one values file per API. DEV, UAT and training live under nonprod; PREPROD and PROD live under prod. |
| `components/` | Shared Service, Route and plugin settings used by the renderer. |
| `governance/` | Naming, required plugin and prohibited configuration rules. |
| `Jenkinsfile` | Credential-free merge request validation. |
| `pipelines/` | Trusted preview, packaging, deployment, rollback and drift jobs; target and credential references. |
| `scripts/`, `tests/` | Rendering, validation, release integrity and delivery checks. |
| `examples/` | Runnable synthetic HTTP backend for both sample contracts. |
| `templates/openapi/` | Generic onboarding contract and method reference. |

Developers author routes once in OpenAPI. For `apis/billing/payments` the renderer assigns the identity `billing-payments`, generates routes, selects the environment backend and applies the common plugins. The rendered file carries `_info.select_tags: [owner-billing-payments]` and matching entity tags. decK uses that scope for diff, sync, rollback and drift. Git stores source; Jenkins retains rendered packages, checksums and deployment receipts.

## Delivery path

```mermaid
flowchart TD
  MR[GitLab merge request] --> CI[Scan and validate all API contracts]
  CI --> M[Reviewed protected main]
  M --> D[Package and automatically deploy enabled DEV APIs]
  D --> V[Verify zero diff and HTTP smoke tests]
  V --> T[Sign protected release tag on tested commit]
  T --> P[Build immutable tagged package]
  P --> U[Manual UAT approval and deployment]
  P --> TR[Manual training approval and deployment]
  U --> PP[Manual PREPROD deployment with two approvers]
  PP --> PR[Manual PROD deployment with two approvers]
  PR --> DR[Scheduled read-only drift check]
  PR --> RB[Manual rollback to known-good package]
```

The release job verifies that the tagged package contains the same DEV state that passed in DEV. Higher environments use the tagged package, a destination-specific approval and proof of successful predecessor delivery. Environment promotion requires no file edits once provisioned.

**Start here:** Run the [Jenkins setup and delivery walkthrough](docs/DELIVERY.md). To onboard another API, follow the [contract template guide](templates/openapi/README.md). Platform owns gateways, network, control planes and Terraform. APIOps owns API configuration, shared rules, delivery and evidence.
