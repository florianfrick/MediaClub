# Optional Apple identity provider at deploy time

## Decision

The Apple identity provider is optional in `MediaClubStack`. The three
non-secret Apple inputs (`appleClientId`, `appleTeamId`, `appleKeyId`) are
all-or-nothing: pass all three to enable Sign in with Apple, or omit all three
for a Google-only deployment.

- Google (`googleClientId` and `/mediaclub/google/client-secret`) is always
  required.
- When Apple is omitted, the stack creates only the `GoogleIdp` custom
  resource, the Android app client lists only `Google` in
  `SupportedIdentityProviders`, and the IdP config role's `ssm:GetParameter`
  grant covers only the Google secret parameter.
- When all three Apple values are present, the stack is unchanged from
  decision 0008: `AppleIdp` is created from `/mediaclub/apple/private-key` and
  the app client supports both `Google` and `SignInWithApple`.
- A partial Apple configuration fails at synth time with an explicit error
  instead of silently dropping Apple.
- Enabling Apple later is a normal stack update with all three values plus a
  real `.p8` key stored in SSM; no code change is needed.

## Why

Apple Account creation was blocked for the maintainer (Apple anti-abuse
rejections and recovery 503s), so no real Apple Services ID, Team ID, Key ID,
or `.p8` key exists yet. `docs/DESIGN.md` still requires Google and Apple
federation; the Android books-only slice only needs Google, so a Google-only
deploy unblocks the release without removing Apple support. Placeholder Apple
values are not an option: Cognito rejects a placeholder private key with
`InvalidParameterException` ("Provided private key cannot be used for Sign in
with Apple"), which rolled back the first deploy attempt.

## Rules out

- Deploying with placeholder Apple IDs or a placeholder private key.
- Silently ignoring a partial Apple configuration.
- Removing the Apple IdP code path, custom resource handler, or tests.
- Treating Google-only as the permanent auth design; it is a deployment
  configuration until Apple credentials exist.

## Trade-off

While deployed Google-only, the app client cannot sign in with Apple, and an
iOS client would need the Apple stack update first. Enabling Apple later adds
one custom resource, one provider name, and one SSM ARN to the template, which
CloudFormation applies as an in-place update of the app client and IdP role.
