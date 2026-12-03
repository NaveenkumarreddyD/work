# Set up the two Jenkins jobs

Create two standalone Pipeline-from-SCM jobs. Pin both script definitions to an admin-controlled tooling ref. Restrict job configuration, Replay, SCM credentials and release storage to trusted administrators. Disable the previous Build, Preview and per-environment Deploy jobs and their triggers before switching writers.

| Job | Script path | Trigger |
|---|---|---|
| Validate API & Deploy DEV | Jenkinsfile | GitLab main push or manual Build with Parameters |
| Promote API | pipelines/Promote.Jenkinsfile | Manual Build Now only |

## GitLab and agents

Protect main and signed annotated release tags matching kong-vX.Y.Z or kong-vX.Y.Z-rcN. Keep required GitLab reviews. If Jenkins MR validation was a required status, remove that specific requirement. Install trusted signing public keys on delivery agents. Enable Jenkins Pipeline, Git, Credentials Binding, Pipeline Utility Steps and Lockable Resources.

On the first job configure an authenticated GitLab webhook adapter, such as Generic Webhook Trigger, with these environment variable mappings. Use the project-specific webhook credential, restrict the caller to your GitLab instance and disable payload logging. Subscribe to main pushes. Disable merge-request and tag-push subscriptions. Manual runs deploy protected main. CREATE_RELEASE_TAG defaults to false and applies only to manual runs. Leave the second job free of triggers.

| Variable | GitLab payload JSONPath |
|---|---|
| GL_KIND | $.object_kind |
| GL_REF | $.ref |
| GL_AFTER | $.after |

Give the combined job the DEV deployment credential. Give the promotion job access to the approved higher-environment credentials through its restricted Jenkins folder.

Set repository_url, scm_credentials_id and release_registry in pipelines/settings.json. Provision the registry as a restricted persistent directory shared by both jobs. Back up its package, identity and receipt records together. The promotion selector lists published packages. A missing API/tag combination or missing predecessor fails before deployment.

Use Linux agents with Git/GPG, Bash, pinned decK and Gitleaks, Python and the packages in requirements.lock. Protected main and release builds run trusted reviewed code. Restrict signing and changes to tooling, job settings and governance via CODEOWNERS.

## Configure the destinations

For each environment, configure the control plane, Konnect address and Jenkins Secret Text credential ID. DEV needs no approver list. On manual runs Jenkins prompts the initiating developer; webhook runs use the DEV job’s Build permission. Restrict that permission to the developers allowed to deploy. For UAT, training, PREPROD and PROD, set each target’s approvers field to a comma-separated string of authorized Jenkins user IDs or group names. Any one listed reviewer can approve that environment. Jenkins administrators retain their built-in override. Confirm your expected GitLab/Jenkins group membership. Enable each environment target and API overlay only after replacing placeholders for owner, backend, OIDC issuer/audience/role and policy values. Keep secret values in Jenkins or approved vault references. Deletions require explicit approval and configured encrypted backup storage. DEV rejects deletions. Configure named GitLab domain reviewers and Jenkins approval groups before enabling writes.

Each enabled DEV API is diffed independently. Unchanged APIs receive a read-only verification receipt; higher promotions still require approval on an empty plan. A changed plan requires a fresh run and review. The build stops at the first failure and reports pending APIs in dev-summary.json. Disabling or removing an API with a DEV deployment receipt triggers retirement review. Coordinate draining traffic, scoped removal and registry lifecycle with Platform before removing its source. Retain immutable receipts for audit. Configuration verification covers gateway state; record functional UAT acceptance separately before production.

The first job serializes DEV runs. For tag creation, configure tag_push_credential as a restricted GitLab HTTPS username/password credential (token as password), Jenkins Git tool Default, and a Git signing identity on the trusted signing agent. Authorize that identity to create protected release tags in GitLab; restrict force updates and deletion. Protect job Build and Replay permissions. Verify signing public keys are trusted on promotion agents. A checked manual build creates the signed tag after every enabled API has passed DEV. A failed deployment or zero enabled APIs prevents tagging. If publication fails after the tag was pushed, retry with the same version while main still points to that commit. An existing tag on a different commit is rejected. Use Promote API for higher environments. Higher-environment approval captures the ticket. DEV records the confirming user and Jenkins build reference. The same control-plane lock covers planning, approval, rechecking the plan, syncing and the zero-diff check. To restore an earlier release, manually select its retained tag and target, review the reverse diff and follow the normal approval gates.

## Verify the rollout

Merge a reviewed change and inspect the DEV receipt. Run the DEV job with CREATE_RELEASE_TAG checked and a version to publish a signed release. On first adoption run DEV and package a new tag with the updated tooling to populate the registry. Start Promote API and verify that selecting PREPROD before UAT fails. Promote to UAT, then confirm the receipt and the routes in Konnect. Validate webhook delivery, GitLab status reporting, agent access, signature trust and Jenkins group enforcement in your installation.
