#!/usr/bin/env node
import * as cdk from "aws-cdk-lib";
import { MediaClubStack } from "../lib/mediaclub-stack";

const app = new cdk.App();

function contextOrEnv(contextKey: string, envNames: string[]): string | undefined {
  const fromContext = app.node.tryGetContext(contextKey);
  if (typeof fromContext === "string" && fromContext.trim().length > 0) {
    return fromContext.trim();
  }
  for (const name of envNames) {
    const value = process.env[name];
    if (value && value.trim().length > 0) {
      return value.trim();
    }
  }
  return undefined;
}

const region =
  contextOrEnv("region", ["CDK_REGION", "AWS_REGION", "CDK_DEFAULT_REGION"]) ?? "us-east-1";
const account = contextOrEnv("account", ["CDK_ACCOUNT", "CDK_DEFAULT_ACCOUNT"]);

const googleClientId = contextOrEnv("googleClientId", ["GOOGLE_CLIENT_ID"]);
const appleClientId = contextOrEnv("appleClientId", ["APPLE_CLIENT_ID"]);
const appleTeamId = contextOrEnv("appleTeamId", ["APPLE_TEAM_ID"]);
const appleKeyId = contextOrEnv("appleKeyId", ["APPLE_KEY_ID"]);

const missing: string[] = [];
if (!googleClientId) missing.push("googleClientId (env GOOGLE_CLIENT_ID)");
if (missing.length > 0) {
  throw new Error(
    "Missing federated IdP configuration: " +
      missing.join(", ") +
      ". Pass CDK context (-c key=value) or environment variables. " +
      "Secrets are read from SSM SecureString parameters, never from context or env.",
  );
}

// Apple federation is all-or-nothing: pass all three Apple values to enable
// Sign in with Apple, or omit all three for a Google-only deployment.
const appleValues = [
  ["appleClientId", appleClientId],
  ["appleTeamId", appleTeamId],
  ["appleKeyId", appleKeyId],
] as const;
const missingApple = appleValues.filter(([, value]) => !value).map(([key]) => key);
if (missingApple.length > 0 && missingApple.length < appleValues.length) {
  throw new Error(
    "Incomplete Apple IdP configuration: missing " +
      missingApple.join(", ") +
      ". Pass all of appleClientId, appleTeamId, and appleKeyId, or omit all three " +
      "for a Google-only deployment.",
  );
}

new MediaClubStack(app, "MediaClubStack", {
  env: { account, region },
  googleClientId: googleClientId!,
  appleClientId,
  appleTeamId,
  appleKeyId,
  googleClientSecretParamName: contextOrEnv("googleClientSecretParam", [
    "GOOGLE_CLIENT_SECRET_PARAM",
  ]),
  googleClientSecretVersion: contextOrEnv("googleClientSecretVersion", [
    "GOOGLE_CLIENT_SECRET_VERSION",
  ]),
  applePrivateKeyParamName: contextOrEnv("applePrivateKeyParam", ["APPLE_PRIVATE_KEY_PARAM"]),
  applePrivateKeyVersion: contextOrEnv("applePrivateKeyVersion", [
    "APPLE_PRIVATE_KEY_VERSION",
  ]),
  hardcoverApiTokenParamName: contextOrEnv("hardcoverApiTokenParam", [
    "HARDCOVER_API_TOKEN_PARAM",
  ]),
  hardcoverApiTokenKmsKeyArn: contextOrEnv("hardcoverApiTokenKmsKeyArn", [
    "HARDCOVER_API_TOKEN_KMS_KEY_ARN",
  ]),
  tmdbApiTokenParamName: contextOrEnv("tmdbApiTokenParam", ["TMDB_API_TOKEN_PARAM"]),
  tmdbApiTokenKmsKeyArn: contextOrEnv("tmdbApiTokenKmsKeyArn", ["TMDB_API_TOKEN_KMS_KEY_ARN"]),
  firebaseServiceAccountParamName: contextOrEnv("firebaseServiceAccountParam", [
    "FIREBASE_SERVICE_ACCOUNT_PARAM",
  ]),
  firebaseServiceAccountKmsKeyArn: contextOrEnv("firebaseServiceAccountKmsKeyArn", [
    "FIREBASE_SERVICE_ACCOUNT_KMS_KEY_ARN",
  ]),
  cognitoDomainPrefix: contextOrEnv("cognitoDomainPrefix", ["COGNITO_DOMAIN_PREFIX"]),
  callbackUrl: contextOrEnv("callbackUrl", ["COGNITO_CALLBACK_URL"]),
  logoutUrl: contextOrEnv("logoutUrl", ["COGNITO_LOGOUT_URL"]),
  lambdaAssetPath: contextOrEnv("lambdaAssetPath", ["LAMBDA_ASSET_PATH"]),
  tableName: contextOrEnv("tableName", ["TABLE_NAME"]),
  alertEmail: contextOrEnv("alertEmail", ["ALERT_EMAIL"]),
});
