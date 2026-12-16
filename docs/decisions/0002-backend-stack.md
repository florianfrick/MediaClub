# Backend stack

## Decision

Use AWS for the backend, with a hard target of $0-2 per month
at low traffic:

- **Database:** Amazon DynamoDB in on-demand capacity mode. No relational SQL
  database.
- **API:** API Gateway HTTP API calling AWS Lambda. The Lambda is Kotlin/JVM
  and reuses `:core:domain`, so the backend and Android app share the same
  rules.
- **Secrets:** SSM Parameter Store SecureString for `HARDCOVER_API_TOKEN`.
- **Auth:** Amazon Cognito with Google and Apple federation, added later. The
  schema and API carry a `user_id` from day one; until Cognito exists, a
  dev-only identity stub is used and the backend is not exposed without auth.
- **Clients:** The Android app never talks to DynamoDB directly. All access goes
  through the API.

## Why

The app's data volume is small (metadata, progress, ratings, short answers,
completion dates, votes), so storage is not the cost driver. SQL on AWS has a
minimum running cost: RDS is roughly $14/month, and Aurora Serverless v2 bills
a minimum 0.5 ACU (~$0.06/hour) while awake even with scale-to-zero, which
exceeds a $2 cap under normal daily use. DynamoDB on-demand has no idle charge,
has a 25 GB storage free tier, and its request costs are negligible at this
traffic level.

DynamoDB drops joins, foreign keys, and row-level security, so integrity and
access rules move into the shared Kotlin domain and API layer, backed by
DynamoDB primitives:

- Composite keys enforce uniqueness (for example one vote per member per
  proposal and one participation row per member per item).
- Condition expressions guard state transitions and use a `version` attribute
  for optimistic concurrency.
- `TransactWriteItems` keeps multi-item changes atomic (vote plus proposal
  counters, approved proposal plus its effect, member leaving plus removing
  them from active votes).
- The API allows only the owning member to write their data and grants clubs
  read access only while the membership and item access flags allow it.

## Rules out

- Aurora Serverless v2, RDS, and other SQL databases on AWS for now.
- DynamoDB provisioned capacity (on-demand only, to avoid idle cost).
- Direct client access to the database.
- Relying on database-level row security or foreign keys; those invariants
  must live in the domain/API layer and tests.
- Ad-hoc SQL reporting; analytics would later export to S3/Athena.
