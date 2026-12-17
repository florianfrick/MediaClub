# Usernames and direct email/password sign-in

`docs/DESIGN.md` says account creation/login/signout and "Amazon Cognito with
Google and Apple federation; no custom password storage" without deciding
whether Cognito's own email/password sign-in is offered or whether members have
a username. This note records the "auth identities" slice: direct email/password
signup/sign-in through Cognito Managed Login plus a member-chosen username that
works as a sign-in alias and as the club display name.

## Decision

- **User pool sign-in aliases:** replace the email-as-username pool with an
  alias-mode pool: `signInAliases: { username: true, email: true, preferredUsername: true }`
  (`AliasAttributes: [email, preferred_username]`, no `UsernameAttributes`).
  Cognito's internal `username` is an opaque generated id; users sign in with
  either their email or their chosen username. Username/email alias sign-in
  applies to Cognito-native (email/password) accounts; federated Google/Apple
  accounts have no Cognito password, so they keep signing in with their
  provider and use the username as their club display name. Aliases are matched
  case-insensitively (`signInCaseSensitive: false`). Email stays a required,
  auto-verified, mutable attribute; `preferred_username` is optional and
  mutable. Alias settings and the schema's required attributes are immutable
  after pool creation, so this requires a **new user pool**; the old pool is
  retained by its `RemovalPolicy.RETAIN` and can be deleted by hand. Because
  CloudFormation treats `AliasAttributes` as an updatable property and fails
  the update in Cognito, the pool construct id is `UserPoolV2`: the changed
  logical id forces CloudFormation to create a new pool and remove the old one
  from the stack (retained) instead of updating it in place. Because the old
  pool keeps its domain prefix, the replacement deployment uses a new
  `cognitoDomainPrefix` (e.g. `flo-mediaclub-v2`). No user data is migrated:
  the same federated account gets a new `sub` in the new pool, and rows keyed
  by the old `sub` stay orphaned.
- **Direct email/password sign-in:** add the built-in `COGNITO` provider to the
  Android app client's `supportedIdentityProviders` alongside Google (and Apple
  when configured). Self-signup and email auto-verification were already on, so
  Managed Login now offers email/password sign-up and sign-in. Cognito's default
  email sender is used for verification codes; a custom SES sender is out of
  scope for this slice.
- **Password policy:** explicit minimum 8 characters with lowercase, uppercase,
  and digit required; symbols are not required (Cognito's default would require
  a symbol). No MFA, no password history, no custom password storage in the app.
- **Saving the username:** Managed Login's sign-up form cannot set
  `preferred_username` (Cognito only allows it after the account is confirmed),
  and federated users have no sign-up form at all. After the first sign-in the
  app checks the ID token for `preferred_username`; if it is missing it shows a
  "Choose a username" screen and calls `UpdateUserAttributes` with the access
  token. To allow that call, the app client adds the
  `aws.cognito.signin.user.admin` OAuth scope (allowed on the client and
  requested by the app). The app then refreshes tokens so the ID token carries
  the new claim. Uniqueness is enforced by Cognito; an `AliasExistsException`
  is shown as "That username is already taken."
- **Username rules (`core/domain/Username.kt`):** trim input; 3 to 30
  characters; letters, digits, periods, underscores, and hyphens only; must
  start and end with a letter or digit. These are stricter than Cognito's
  `preferred_username` character set so usernames stay readable as display
  names. Changing a username later is not part of this slice.
- **Display name:** the client prefers the `preferred_username` ID-token claim
  for `memberName` on club create/join/invite create, then falls back to the
  existing chain (`name`, `given_name` + `family_name`, email local part). The
  server-side `memberName` rules from `0011-invites-join-leave.md` are unchanged.
- **Stored session safety:** `SharedPrefsTokenStore` records the app client id
  that issued the tokens and discards a stored session whose client id differs,
  so an app updated across a pool/client replacement starts signed out instead
  of sending an old token to the new API.
- **Managed Login branding:** Managed Login v2 requires a
  `ManagedLoginBranding` style assigned to the app client. New app clients do
  not inherit a default style, and without one the hosted page answers "Login
  pages unavailable". The stack creates `AWS::Cognito::ManagedLoginBranding`
  with `UseCognitoProvidedValues: true` bound to the Android client.
- **IdP custom resource on pool replacement:** the deploy-time IdP handler
  upserts providers on the current pool and no longer deletes the old pool's
  provider when the pool is replaced; the role is only granted access to the
  current pool, and the old pool is removed/retained by CloudFormation
  separately.
- **API/backend:** no backend changes. The HTTP API authorizer points at the
  new pool and client through the stack; the Lambda still identifies members by
  the JWT `sub`.

## Why

Cognito's own user pool handles password hashing, email verification, and
alias uniqueness without custom password storage, matching the design's
"be responsible with sensitive user data" goal. Alias mode gives a single
identity that can sign in with either email or username while keeping the
federated (Google/Apple) and email/password accounts in one pool. Prompting
after first sign-in is the only flow that works uniformly for federated and
email users.

## Rules out

- Editing the existing pool in place to change sign-in identifiers (not
  supported by Cognito).
- Migrating or bulk-rewriting old-pool users or old `sub`-keyed rows.
- Storing or checking passwords in the app or backend.
- Letting users pick a username during Managed Login signup, or changing it
  later in this slice.
- Requiring symbols in passwords, or adding MFA/SES in this slice.
