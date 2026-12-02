# Set up the two Jenkins jobs

Create two standalone Pipeline-from-SCM jobs. Pin both script definitions to an admin-controlled tooling ref. Restrict job configuration, Replay, SCM credentials and release storage to trusted administrators. Disable the previous Build, Preview and per-environment Deploy jobs and their triggers before switching writers.

| Job | Script path | Trigger |
|---|---|---|
| Validate API & Deploy DEV | Jenkinsfile | GitLab merge-request, main push and release-tag push events |
| Promote API | pipelines/Promote.Jenkinsfile | Manual Build Now only |

## GitLab and agents

Protect main and signed annotated release tags matching kong-vX.Y.Z or kong-vX.Y.Z-rcN. Configure merge-request checks for the latest revision and required reviews. Install trusted signing public keys on delivery agents. Enable Jenkins Pipeline, Git, Credentials Binding, Pipeline Utility Steps and Lockable Resources.

On the first job configure an authenticated GitLab webhook adapter, such as Generic Webhook Trigger, with these environment variable mappings. Use the project-specific webhook credential, restrict the caller to your GitLab instance and disable payload logging. Subscribe to MR, push and tag push events. The Jenkinsfile ignores unrelated events. A manual replay takes an explicit SOURCE_REF, such as refs/heads/main. Leave the second job free of triggers.

| Variable | GitLab payload JSONPath |
|---|---|
| GL_KIND | $.object_kind |
| GL_ACTION | $.object_attributes.action |
| GL_TARGET | $.object_attributes.target_branch |
| GL_IID | $.object_attributes.iid |
| GL_MR_SHA | $.object_attributes.last_commit.id |
| GL_REF | $.ref |
| GL_AFTER | $.after |

Give the combined job the DEV deployment credential. Give the promotion job access to the approved higher-environment credentials through its restricted Jenkins folder.

Set repository_url, scm_credentials_id, release_registry and validation_image in pipelines/settings.json. Provision the registry as a restricted persistent directory shared by both jobs. Back up its package, identity and receipt records together. The promotion selector lists published packages. A missing API/tag combination or missing predecessor fails before deployment.

Use Linux agents with Git/GPG, Bash, pinned decK and Gitleaks, Python and the packages in requirements.lock. The validation agent needs Docker and an approved Linux validation image pinned by digest with Bash, tar, Git, decK, Gitleaks and the Python requirements installed. The MR checkout is streamed into an unprivileged container without network, host mounts, registry access or deployment credentials. Protected main and release builds run trusted reviewed code. Restrict signing and changes to tooling, job settings and governance via CODEOWNERS.

## Configure the destinations

For each environment, configure the control plane, Konnect address and Jenkins Secret Text credential ID. Set approvers for higher environments and second_approvers for PREPROD and PROD. Confirm your expected GitLab/Jenkins group membership. Enable each environment target and API overlay only after replacing placeholders for owner, backend, OIDC issuer/audience/role and policy values. Keep secret values in Jenkins or approved vault references. Deletions require explicit approval and configured encrypted backup storage. Automatic DEV rejects deletions.

The first job processes main and tag builds serially. A tag publishes immutable packages and does not deploy. Use Promote API for higher environments. The first approval captures the ticket. The same control-plane lock covers planning, approval, rechecking the plan, syncing and the zero-diff check. To restore an earlier release, manually select its retained tag and target, review the reverse diff and follow the normal approval gates.

## Verify the rollout

Run an MR build, merge and inspect the DEV receipt, then push a signed tag on that exact commit. On first adoption run DEV and package a new tag with the updated tooling to populate the registry. Start Promote API and verify that selecting PREPROD before UAT fails. Promote to UAT, then confirm the receipt and the routes in Konnect. Validate webhook delivery, GitLab status reporting, agent access, signature trust and Jenkins group enforcement in your installation.
