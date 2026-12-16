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
if (!appleClientId) missing.push("appleClientId (env APPLE_CLIENT_ID)");
if (!appleTeamId) missing.push("appleTeamId (env APPLE_TEAM_ID)");
if (!appleKeyId) missing.push("appleKeyId (env APPLE_KEY_ID)");
if (missing.length > 0) {
  throw new Error(
    "Missing federated IdP configuration: " +
      missing.join(", ") +
      ". Pass CDK context (-c key=value) or environment variables. " +
      "Secrets are read from SSM SecureString parameters, never from context or env.",
  );
}

new MediaClubStack(app, "MediaClubStack", {
  env: { account, region },
  googleClientId: googleClientId!,
  appleClientId: appleClientId!,
  appleTeamId: appleTeamId!,
  appleKeyId: appleKeyId!,
  googleClientSecretParamName: contextOrEnv("googleClientSecretParam", [
    "GOOGLE_CLIENT_SECRET_PARAM",
  ]),
  applePrivateKeyParamName: contextOrEnv("applePrivateKeyParam", ["APPLE_PRIVATE_KEY_PARAM"]),
  hardcoverApiTokenParamName: contextOrEnv("hardcoverApiTokenParam", [
    "HARDCOVER_API_TOKEN_PARAM",
  ]),
  cognitoDomainPrefix: contextOrEnv("cognitoDomainPrefix", ["COGNITO_DOMAIN_PREFIX"]),
  callbackUrl: contextOrEnv("callbackUrl", ["COGNITO_CALLBACK_URL"]),
  logoutUrl: contextOrEnv("logoutUrl", ["COGNITO_LOGOUT_URL"]),
  lambdaAssetPath: contextOrEnv("lambdaAssetPath", ["LAMBDA_ASSET_PATH"]),
  tableName: contextOrEnv("tableName", ["TABLE_NAME"]),
});
