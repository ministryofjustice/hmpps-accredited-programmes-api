# Action plan: Production read replica for Datahub ingestion (APG-2659)

Goal: create a read replica of the Production RDS (Postgres) so HMPPS Data Hub
can ingest via AWS DMS (CDC) without affecting the operational database.

Most infrastructure changes are made in the
[Cloud Platform Environments](https://github.com/ministryofjustice/cloud-platform-environments)
repo (our namespace `rds.tf`/`variables.tf`), **not** this repo. Look at another
DPS team's namespace for a worked example. Follow the Datahub guide
"Configure DPS RDS Service for Datahub Ingestion | Read Replica" for the latest
instructions.

## Who does what

| Step | Owner | Action |
|------|-------|--------|
| 0 | Us | Prepare environment / create read replica |
| 1 | Us | Setup connectivity |
| 2 | Us | Configure parameter groups |
| 3 | Us | Setup Postgres user, share credentials |
| 4 | Datahub | Extract contracts |
| 5 | Datahub | Configure logical replication (manual slot on replica) |
| 6 | Datahub | Configure DMS source endpoint |

## Stage by stage (what to do next)

Terraform for steps 0-2 is in
[cloud-platform-environments#48567](https://github.com/ministryofjustice/cloud-platform-environments/pull/48567) (Prod)
and [#48606](https://github.com/ministryofjustice/cloud-platform-environments/pull/48606) (Preprod, separate PR as only one namespace per PR is allowed; do Preprod first to test)
(`namespaces/live.cloud-platform.service.justice.gov.uk/<namespace>/resources/rds-postgresql.tf`).

| Stage | Owner | What to do | Status |
|-------|-------|------------|--------|
| A. Terraform PR | Us | Add replica, Datahub SG, parameter groups (steps 0-2). | Done - draft PR open, GitHub checks and `plan-live` pass |
| B. Review plan | Us | Confirm plan: replica created, primary updated in place (no destroy/replace), static params `pending-reboot`, `hot_standby_feedback` on replica only. | Done - final plan on `2d66ec7`: 10 add, 2 change, 0 destroy; apply also removed the old unused `-upgrade` parameter group |
| A2. Preprod trial | Us | Preprod PR #48606 merged. First apply failed with `InvalidDBInstanceState: DB instance is not in the available state` on `CreateDBInstanceReadReplica` (primary was busy applying its new parameter group). Wait for primary `Available`, then re-run the apply; Terraform only creates the missing resources. | Retry PR #48867 merged; `apply-namespace-changes-live#27293` succeeded and secret `rds-postgresql-read-replica-output` exists. Replica created. Primary rebooted self-service from the service pod (`aws rds reboot-db-instance`; IRSA covers the primary only); replica rebooted by Cloud Platform. Verified: `rds.logical_replication=on`, `wal_level=logical`, `pglogical` preloaded, replica `pg_is_in_recovery=t`, `hot_standby_feedback=on` |
| C. Approval | Cloud Platform team | OPA auto-approve fails the allowlist check for a read replica, so request manual approval in #ask-cloud-platform. Mark PR ready for review. | Done - manually approved by Cloud Platform |
| D. Merge and apply | Us / Cloud Platform | Before merging, check the Prod primary is `Available` (RDS console) and has no pending modifications, and get a fresh `plan-live` on the latest commit (`2d66ec736e`) - lesson from the Preprod failure. Merge PR. Apply creates the replica and attaches the new parameter group to the primary. | Done - PR #48567 merged; `apply-namespace-changes-live#27302` succeeded (10 added, 2 changed, 1 destroyed). Replica `hmpps-accredited-programmes-prod-read-replica` (Postgres 16.15, `db.t4g.medium`, multi-AZ, no backups) created in ~23 min; secret `rds-postgresql-read-replica-output` exists; primary on parameter group `cloud-platform-36754f4afedbe608`, replica on `cloud-platform-47bb22cbdc139c25` |
| E. Reboot primary | Us | Primary parameter group moves from `default.postgres16` to the custom group. Reboot in an agreed window so `rds.logical_replication` and `shared_preload_libraries` take effect. Then reboot replica if it shows `pending-reboot`. The apply did not reboot the primary, so `rds.logical_replication` and `shared_preload_libraries` are still `pending-reboot`. | Done 2026-12-01 - primary rebooted 07:13 UTC (~1 min downtime, via temporary pod with the AWS CLI on the service account); replica rebooted by Cloud Platform |
| F. Verify parameters | Us | Check `SHOW rds.logical_replication;`, `SHOW shared_preload_libraries;`, replica `SHOW hot_standby_feedback;`, and that the replica is in sync. | Done - both: `rds.logical_replication=on`, `wal_level=logical`, `pglogical` preloaded; replica: `pg_is_in_recovery=t`, `hot_standby_feedback=on`, lag ~8s |
| G. Postgres user | Us (DB admin) | On the primary: create `digital_prison_reporting`, grant `rds_superuser` and `rds_replication`; verify grants. | Done 2026-12-01 - role already existed (login, `pg_read_all_data`, no password set by us); added `rds_superuser` and `rds_replication`, verified on primary and replica. Password reset 2026-12-01 to a random alphanumeric value and login verified on primary and replica; share via H2 |
| H1. Request Datahub AWS access | Us | Email/Slack Datahub a single point-of-contact email. Datahub raise a ticket, add us to the `hmpps-digital-prison-reporting` GitHub team and create the Terraform-managed placeholder secrets (Prod placeholder may lag non-Prod). | Done 2026-12-01 - request sent. 2026-12-07 Datahub replied: **they need Dev too**, and the secret process has **changed** to cross-account secret sharing (DHS-643) - see "Cross-account secret sharing". Superseded H2 below |
| H2. Share credentials | Us | In the Datahub AWS account (eu-west-2, role `modernisation-platform-developer`), edit secret `external/dpr-dps-<service>-source-secrets` (see "Datahub secret format"). Never commit credentials. **Superseded by the cross-account process (below)** - confirm with Datahub whether our service still uses the old manual console flow. | Blocked on Datahub answer |
| I. Extract contracts | Datahub | Extract data contracts using the new user via the DPR jump server. | Waiting on H |
| J. Logical replication | Datahub | `create extension pglogical;` on the primary. Create `dpr_replication_slot` (`test_decoding`) on the replica just before the DMS task starts. | Waiting on I |
| K. DMS endpoint | Datahub | Configure the source endpoint with the replica host and `PluginName=test_decoding;slotName=dpr_replication_slot`. | Waiting on J |
| L. Monitor | Us | Watch replica lag, WAL/disk usage and RDS alerts after ingestion starts. | After K |

## Prerequisites

- [ ] Data Assessment completed with Datahub.
- [ ] Confirm Prod Postgres engine version is **>= 16.x** (Datahub supports 16, 17, 18). Upgrade first if not.
- [ ] Decide which environments get the steps (replica in Prod/Pre-Prod; primary-only connectivity/params in Dev/Pre-Prod to test first).
- [ ] Agree a reboot window for Prod (parameter changes need a reboot).

## Tasks (cloud-platform-environments PRs)

### 0. Create read replica (Prod)
- [ ] Add a `read_replica` module using `cloud-platform-terraform-rds-instance` (pin `ref`) with `replicate_source_db` pointing at the primary RDS.
- [ ] Match engine version and instance class appropriately.

### 1. Connectivity
- [ ] Add variable `mp_dps_sg_name` (default `cloudplatform-mp-dps-sg`).
- [ ] Add `data "aws_security_group" "mp_dps_sg"`.
- [ ] Set `vpc_security_group_ids = [data.aws_security_group.mp_dps_sg.id]` on the primary **and** the read replica (primary only in envs without a replica).

### 2. Parameter groups (primary and replica)
- [ ] `rds.logical_replication = 1` (pending-reboot)
- [ ] `shared_preload_libraries = pglogical` (pending-reboot)
- [ ] `max_wal_size = 1024` (immediate)
- [ ] `wal_sender_timeout = 0` (immediate)
- [ ] `max_slot_wal_keep_size = 40000` (immediate)
- [ ] Replica only: `hot_standby_feedback = 1` (immediate) - required so the replica doesn't invalidate DMS replication slots.
- [ ] Reboot instances (primary, then replica) and verify parameters applied.

> Check existing `shared_preload_libraries` value on the module so we don't overwrite required libraries.

### 3. Postgres user (run on primary; replicates to replica)
- [ ] `CREATE ROLE digital_prison_reporting WITH LOGIN PASSWORD '<pw>';` (no `;`, `+`, `%` in the password)
- [ ] `GRANT rds_superuser TO digital_prison_reporting;`
- [ ] `GRANT rds_replication TO digital_prison_reporting;`
- [ ] Verify via `pg_roles` / `pg_auth_members` query (both grants present).
- [ ] Share credentials with Datahub per "Password Management for Datahub Onboarding" (never commit them).

## Datahub-owned steps (coordinate, don't do)
- [ ] 4. Contract extraction (can use `dpr-dps-data-contract-schema-generation`); via DPR jump server using the new user.
- [ ] 5. Replica slot: Datahub creates `dpr_replication_slot` (`test_decoding`) on the replica **just before** starting the DMS task (otherwise it may be invalidated, `wal_status = lost`). `create extension pglogical;` on the primary.
- [ ] 6. DMS source endpoint using the replica host with extra attributes `PluginName=test_decoding;slotName=dpr_replication_slot`.

## Cross-account secret sharing (new Datahub process, DHS-643)

Datahub replied 2026-12-07 with a new guide, "Cross-Account Secret Sharing, Cloud Platform to Modernisation Platform". CP and MP are in different AWS organisations (different SCPs), so MP cannot assume a role in CP. Instead the **MP account hosts the secret** and **CP writes the credentials into it** via an intermediary IAM role. Datahub then read it inside their own account.

Repos: `modernisation-platform-environments` (MP, secret host, Datahub-owned) and `cloud-platform-environments` (CP, our side).

**MP side (Datahub does this)**
- Add our domain to `probation_domains` in `terraform/environments/digital-prison-reporting/application_variables.json` per environment with `share_with_cloud_platform: true`.
- Module `data_source_secret` creates secret `external/dpr-<service>-source-secrets` (name per module: `external/{project_id}-{ingestion_domain_name}-source-secrets`), encrypted with the shared KMS key `alias/crossaccount-secrets-kms-{env}`. A resource policy gives the CP account root (`754256621582`) read/write. Placeholder values are created; Terraform ignores later changes.
- MP account ID in the example is `771283872747` (`development/...` secret prefix) - confirm per environment.

**CP side (we do this, one namespace per PR)**
- Intermediary IAM role (e.g. `mp-secrets-access-role.tf`): trust policy only for the `manager-concourse` IAM user. Policy allows `secretsmanager:GetSecretValue`, `DescribeSecret`, `PutSecretValue` on the MP secret ARN (wildcard pattern in the example `dpr-crossaccount-assessment-*`) and `kms:Decrypt`, `DescribeKey`, `GenerateDataKey` on the MP KMS key.
- Terraform `aws.secrets` provider alias assumes that role; `aws_secretsmanager_secret_version` writes the JSON (same fields as below) to the MP secret.
- Reference implementation: `hmpps-assess-risks-and-needs-integrations-dev/resources/mp-secrets-access-role.tf` and `rds-assessment-view.tf` in cloud-platform-environments. Copy that, not the abstract description.
- **Two-stage apply** because of IAM propagation delay (~5 min): Stage 1 applies the role/policy with the secret-version resource commented out. Stage 2, after at least 5 minutes, uncomments it and applies again.
- All four layers must allow it or you get `AccessDeniedException`: STS trust, CP IAM policy, MP secret resource policy, MP KMS key policy.

**Findings from the live reference (ARNS prod, `hmpps-assess-risks-and-needs-integrations-prod/resources/`)**
- The guide's examples differ from real code: ARNS prod uses MP account `004723187462` (guide shows `771283872747`; differs per environment) and secret `external/dpr-pr-assess-view-source-secrets-<random suffix>`. ARNS hard-codes the full secret ARN, so we need the real ARN per environment.
- ARNS IAM policy also allows `secretsmanager:UpdateSecret` and `kms:Encrypt`. The MP side must allow our role ARN (`arns-<env>-mp-secrets-access` equivalent) on the secret and the KMS key.
- Terraform manages the DB user (`cyrilgdn/postgresql` provider, `random_password`, `postgresql_grant_role` for `rds_superuser` and `rds_replication`) and writes the secret with `aws_secretsmanager_secret_version` using provider alias `aws.secrets` (assume role). Our `versions.tf` needs the `postgresql` provider added.
- Secret JSON: both `user` and `username`; `heartbeat_endpoint` blank when no replica. For us: Prod and Preprod `endpoint` = replica host, `heartbeat_endpoint` = primary host; Dev (no replica) both = primary host.
- ARNS also writes a `dpr-db-credentials` Kubernetes secret (optional for us).
- Our manually created `digital_prison_reporting` role (Dev, Preprod, Prod) must be **dropped** before the stage 1 apply (Concourse Terraform 1.2.5 cannot import), or Terraform fails with "already exists"; Terraform then creates it and sets its own password. Do not share the manually generated password files; delete them. Ask Datahub if the role name matters (ARNS uses `digital_prison_reporting_user`).

**Findings from the MP repo (`modernisation-platform-environments/terraform/environments/digital-prison-reporting`, reviewed 2026-12-07)**
- We are **not** in `application_variables.json` in any environment yet (no `accredited`/`programmes` entries).
- There are two lists per environment: `dps_domains` (secrets `external/dpr-<domain>-source-secrets` where `<domain>` is like `dps-activities`; plain secrets, **no CP resource policy or KMS key, so CP cannot write to them**) and `probation_domains` (uses the `data_source_secret` module, CP-writable, e.g. `pr-assess-view` -> `external/dpr-pr-assess-view-source-secrets`). Only `probation_domains` supports the new cross-account write.
- Question for Datahub: should our domain go under `probation_domains` (e.g. `pr-accredited-programmes`, `share_with_cloud_platform: true`) or will they extend the module for DPS-style domains? This decides the secret name.
- `create_glue_connection: true` also creates an Athena/Glue connection per probation domain - ask whether they want it for us.
- Secret ARNs have random suffixes, so they can only be read from AWS after Datahub apply.
- MP KMS policy and secret policy trust the CP account root (`754256621582`), so our role ARN needs no MP change; our CP IAM policy is what restricts it.

**Order of work (secret ARN comes later)**
1. Reply to Datahub: yes need Dev; ask them to add our domains (dev, test, preprod, prod) per the new process, confirm service name and that our role ARNs are allowed on the secret and KMS key.
2. Meanwhile, do what doesn't need the ARN: Dev primary PR (SG, parameters, reboot - done 2026-12-07) and the intermediary IAM role + `aws.secrets` provider + postgresql provider and user (stage 1 apply).
3. Once Datahub create the secrets, read each ARN in the Datahub AWS Secrets Manager (eu-west-2, role `modernisation-platform-developer`, correct account per environment).
4. Add the ARN and the `aws_secretsmanager_secret_version` write, wait at least 5 minutes after the IAM change (stage 2 apply).
5. Tell Datahub; they extract contracts, create the slot and configure DMS.

## Datahub secret format (step H2)

Plaintext JSON in `external/dpr-dps-<service>-source-secrets`:

```json
{"db_name":"<DB_NAME>","endpoint":"<REPLICA_ENDPOINT>","heartbeat_endpoint":"<PRIMARY_ENDPOINT>","password":"<PASSWORD>","port":"5432","user":"digital_prison_reporting","username":"digital_prison_reporting"}
```

- `endpoint` is the **read replica** host; `heartbeat_endpoint` is the **primary** host (only used with a replica).
- `user` and `username` must both be set (known duplication on Datahub's side).
- Datahub environments are dev, test, pre-prod, prod. With only 3 environments our lowest maps to both Datahub dev and test.
- If no secrets are listed, check the console region is Europe London (eu-west-2).

## Datahub-run detail (for reference)

- Contracts (step 4): from the DPR jump server (SSM session), `psql` as `digital_prison_reporting`, run the Datahub table-extraction and primary-key queries, save the output.
- Slot (step 5, replica): drop any old slot first (`select pg_drop_replication_slot('dpr_replication_slot');`), then `select * from pg_create_logical_replication_slot('dpr_replication_slot', 'test_decoding');` and confirm in `pg_replication_slots`. Create it only just before the DMS task starts (needs DMS >= 3.6.1).
- Extension (step 5, primary): `create extension pglogical;` then confirm in `pg_extension`.
- DMS endpoint (step 6): `CaptureDdls=false`, `HeartbeatEnable=true`, port 5432, `Username=digital_prison_reporting`, server is the replica host, extra attributes `PluginName=test_decoding;slotName=dpr_replication_slot`.

## Plan to finish the ticket (checklist)
- [x] 1a. Preprod: retry apply succeeded; replica created and secret exists.
- [x] 1b. Preprod: primary and replica rebooted; parameters verified (stage F).
- [x] 2. Prod PR #48567: fresh plan on `2d66ec736e` is as expected (stage B).
- [x] 3. Manual approval obtained (stage C).
- [x] 4. Prod PR merged; apply `#27302` succeeded; replica created (stage D).
- [x] 5. Reboot Prod primary then replica; verify parameters (stages E-F).
- [x] 6. Create `digital_prison_reporting` user (stage G): grants added; password set and verified.
- [x] 7a. Send Datahub access request (stage H1) - sent 2026-12-01.
- [ ] 7b. Reply to Datahub (see "Order of work"): need Dev, add our domains, confirm service name and role ARN allowed.
- [x] 7b. Reply to Datahub sent 2026-12-07; waiting for their answer (domain list and secret name, Glue connection, role ARN, secret contents, DB user name, primary-only Dev).
- [~] 7c. Stage 1 draft PRs raised 2026-12-07 (cloud-platform-environments): Dev #49083, Preprod #49087, Prod #49088. Each adds the `postgresql` provider, the intermediary role `accredited-programmes-<env>-mp-secrets-access` + policy, the Terraform-managed `digital_prison_reporting` user (`rds_superuser`, `rds_replication`, random 32-char password) and a `dpr-db-credentials` k8s secret. MP accounts from the ARNS config: dev `771283872747`, preprod `972272129531`, prod `004723187462`.
  - **Before merging each:** confirm secret name/MP account with Datahub (policy is provisional: `external/dpr-pr-accredited-programmes-source-secrets-*`), and `DROP ROLE digital_prison_reporting;` in that environment (Concourse Terraform 1.2.5 has no import blocks; nothing is connected as the role). Merge Prod in a quiet moment.
  - **Stage 2 (later, per namespace, >= 5 min after stage 1 apply):** add the `aws.secrets` provider (assume the intermediary role) and `aws_secretsmanager_secret_version` with the real secret ARN from Datahub.
  - Remove worktrees afterwards: `../cpe-dev-secrets`, `../cpe-preprod-secrets`, `../cpe-prod-secrets`.
- [ ] 7d. Datahub add our domains on the MP side (their PR in `modernisation-platform-environments`).
- [ ] 8. Datahub: contracts, pglogical, slot, DMS endpoint/task (stages I-K).
- [x] 9. Dev: Datahub confirmed they **need Dev** (2026-12-07). Primary-only (no replica; `endpoint` and `heartbeat_endpoint` both the primary). Done 2026-12-07:
  - PR #49071 (parameters, SG was already attached) merged; Concourse `apply-namespace-changes-live#27483` passed (2 added, 1 changed, 0 destroyed).
  - Primary `cloud-platform-8ec03e49ab6abf06` rebooted 11:19 UTC (about 1 minute); parameter group `in-sync`.
  - Verified: `rds.logical_replication=on`, `wal_level=logical`, `pglogical` preloaded, `max_slot_wal_keep_size=40000`, `wal_sender_timeout=0`.
  - `digital_prison_reporting` already existed; granted `rds_superuser` and `rds_replication` (also has `pg_read_all_data`). No manual password set - expected to be managed by Terraform in the cross-account flow.
  - Still to confirm with Datahub that primary-only Dev is acceptable.
- [ ] 10. Monitor (stage L), update and close APG-2659.

## Verification
- [ ] Replica reachable from Datahub (port 5432 via SG).
- [ ] Replica lag is healthy; `hot_standby_feedback` on.
- [ ] No negative impact on primary (WAL/disk, `max_slot_wal_keep_size`); add/confirm RDS alerts (`rdsAlertsDatabases` in `helm_deploy/values-prod.yaml`).
- [ ] App continues to use the primary only (no config change in this repo expected).

## Risks
- Reboot causes brief Prod downtime - schedule and announce.
- Replication slots retain WAL; monitor disk usage.
- Superuser-level grant for the ingestion user - confirm with Datahub it's required.
- Replica adds cost.

## Open questions
- Which environments get a replica? Decision: Prod and Preprod. Update 2026-12-07: Datahub **do need Dev** (Datahub dev and test both map to our Dev) - do it as a primary-only PR: SG + parameters, no replica; `endpoint` and `heartbeat_endpoint` both the primary).
- Current Prod engine version?
- Who holds the DB admin access to run the user grants?
