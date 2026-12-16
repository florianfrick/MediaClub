import * as fs from "fs";
import * as path from "path";
import * as cdk from "aws-cdk-lib";
import * as apigwv2 from "aws-cdk-lib/aws-apigatewayv2";
import * as authorizers from "aws-cdk-lib/aws-apigatewayv2-authorizers";
import * as integrations from "aws-cdk-lib/aws-apigatewayv2-integrations";
import * as cognito from "aws-cdk-lib/aws-cognito";
import * as dynamodb from "aws-cdk-lib/aws-dynamodb";
import * as lambda from "aws-cdk-lib/aws-lambda";
import * as ssm from "aws-cdk-lib/aws-ssm";
import { Construct } from "constructs";

export const DEFAULT_CALLBACK_URL = "com.flo.mediaclub://callback";
export const DEFAULT_GOOGLE_CLIENT_SECRET_PARAM = "/mediaclub/google/client-secret";
export const DEFAULT_APPLE_PRIVATE_KEY_PARAM = "/mediaclub/apple/private-key";
export const DEFAULT_HARDCOVER_API_TOKEN_PARAM = "/mediaclub/hardcover-api-token";
export const DEFAULT_COGNITO_DOMAIN_PREFIX = "mediaclub-auth";
export const LAMBDA_HANDLER = "com.flo.mediaclub.backend.ApiGatewayHandler";

/**
 * Guards against the Lambda asset becoming a zip-of-zip: CDK's fromAsset zips
 * a directory's contents, so the staged directory must have compiled classes
 * at its root and dependency jars under lib/, with no nested zip files.
 */
function assertLambdaAssetLayout(assetPath: string): void {
  if (!fs.existsSync(assetPath) || !fs.statSync(assetPath).isDirectory()) {
    throw new Error(
      `Lambda asset directory not found at ${assetPath}. ` +
        "Run `:backend:buildLambdaArtifact` before synth/deploy.",
    );
  }
  const handlerClass = `${LAMBDA_HANDLER.replace(/\./g, "/")}.class`;
  if (!fs.existsSync(path.join(assetPath, handlerClass))) {
    throw new Error(
      `Lambda asset at ${assetPath} is missing ${handlerClass} at its root. ` +
        "Run `:backend:buildLambdaArtifact` to stage unpacked classes; do not nest a zip.",
    );
  }
  const libDir = path.join(assetPath, "lib");
  const libJars = fs.existsSync(libDir)
    ? fs.readdirSync(libDir).filter((entry) => entry.toLowerCase().endsWith(".jar"))
    : [];
  if (libJars.length === 0) {
    throw new Error(
      `Lambda asset at ${assetPath} has no dependency jars under lib/. ` +
        "Run `:backend:buildLambdaArtifact`.",
    );
  }
  const nestedZips = fs
    .readdirSync(assetPath)
    .filter((entry) => entry.toLowerCase().endsWith(".zip"));
  if (nestedZips.length > 0) {
    throw new Error(
      `Lambda asset at ${assetPath} contains nested zip file(s): ${nestedZips.join(", ")}. ` +
        "Stage unpacked classes and jars so CDK creates a single Lambda zip.",
    );
  }
}

export interface MediaClubStackProps extends cdk.StackProps {  /** Google OAuth web client id (not a secret; from CDK context/env). */
  readonly googleClientId: string;
  /** Apple Services ID used for Sign in with Apple (not a secret; from CDK context/env). */
  readonly appleClientId: string;
  readonly appleTeamId: string;
  readonly appleKeyId: string;
  /** SSM SecureString parameter holding the Google OAuth client secret. */
  readonly googleClientSecretParamName?: string;
  /** SSM SecureString parameter holding the Apple private key (.p8 contents). */
  readonly applePrivateKeyParamName?: string;
  /** SSM SecureString parameter name for HARDCOVER_API_TOKEN (referenced, never resolved). */
  readonly hardcoverApiTokenParamName?: string;
  readonly cognitoDomainPrefix?: string;
  readonly callbackUrl?: string;
  readonly logoutUrl?: string;
  /** Directory containing mediaclub-backend.zip built by `:backend:buildLambdaArtifact`. */
  readonly lambdaAssetPath?: string;
  readonly tableName?: string;
}

/**
 * One stack for the books-only deployed slice: DynamoDB on-demand table,
 * Kotlin Lambda behind an API Gateway HTTP API with a Cognito JWT authorizer,
 * and a Cognito Essentials user pool with Google/Apple federation and managed
 * login. Secrets are SSM SecureString references only.
 */
export class MediaClubStack extends cdk.Stack {
  public readonly table: dynamodb.Table;
  public readonly apiFunction: lambda.Function;
  public readonly httpApi: apigwv2.HttpApi;
  public readonly userPool: cognito.UserPool;
  public readonly userPoolClient: cognito.UserPoolClient;
  public readonly userPoolDomain: cognito.UserPoolDomain;

  constructor(scope: Construct, id: string, props: MediaClubStackProps) {
    super(scope, id, props);

    const callbackUrl = props.callbackUrl ?? DEFAULT_CALLBACK_URL;
    const logoutUrl = props.logoutUrl ?? callbackUrl;
    const googleSecretParam =
      props.googleClientSecretParamName ?? DEFAULT_GOOGLE_CLIENT_SECRET_PARAM;
    const applePrivateKeyParam =
      props.applePrivateKeyParamName ?? DEFAULT_APPLE_PRIVATE_KEY_PARAM;
    const hardcoverTokenParam =
      props.hardcoverApiTokenParamName ?? DEFAULT_HARDCOVER_API_TOKEN_PARAM;
    const domainPrefix = props.cognitoDomainPrefix ?? DEFAULT_COGNITO_DOMAIN_PREFIX;
    const lambdaAssetPath =
      props.lambdaAssetPath ?? path.join(__dirname, "..", "..", "backend", "build", "lambda");
    assertLambdaAssetLayout(lambdaAssetPath);

    this.table = new dynamodb.Table(this, "ClubTable", {
      tableName: props.tableName ?? "MediaClub",
      partitionKey: { name: "PK", type: dynamodb.AttributeType.STRING },
      sortKey: { name: "SK", type: dynamodb.AttributeType.STRING },
      billingMode: dynamodb.BillingMode.PAY_PER_REQUEST,
      // Member-owned data must survive stack updates/deletes by accident.
      removalPolicy: cdk.RemovalPolicy.RETAIN,
    });

    // HARDCOVER_API_TOKEN is only referenced by SSM parameter name; its value is
    // never read at synth/deploy time and is fetched at runtime by the Lambda.
    const hardcoverParam = ssm.StringParameter.fromSecureStringParameterAttributes(
      this,
      "HardcoverApiTokenParam",
      { parameterName: hardcoverTokenParam, version: 1 },
    );

    // CloudFormation resolves SSM SecureString dynamic references inside the
    // identity provider's ProviderDetails resource properties at deploy time.
    cdk.Validations.of(this).acknowledge({
      id: "CloudFormation-Validate::E1027",
      reason:
        "Google client secret and Apple private key are SSM SecureString dynamic references in identity provider properties.",
    });

    this.apiFunction = new lambda.Function(this, "ApiHandler", {
      functionName: "mediaclub-api",
      runtime: lambda.Runtime.JAVA_21,
      handler: LAMBDA_HANDLER,
      code: lambda.Code.fromAsset(lambdaAssetPath),
      memorySize: 512,
      timeout: cdk.Duration.seconds(15),
      environment: {
        TABLE_NAME: this.table.tableName,
        MEDIACLUB_REGION: this.region,
        HARDCOVER_API_TOKEN_PARAMETER: hardcoverTokenParam,
        // DYNAMODB_ENDPOINT is intentionally absent in the deployed path.
      },
    });
    this.table.grantReadWriteData(this.apiFunction);
    // Only the parameter name is referenced in this slice; runtime token reads
    // will also need kms:Decrypt for the parameter's key if it is customer-managed.
    hardcoverParam.grantRead(this.apiFunction);

    this.userPool = new cognito.UserPool(this, "UserPool", {
      userPoolName: "mediaclub-users",
      // Essentials is required for managed login and OIDC federation; Lite
      // lacks managed login branding and advanced federation features.
      featurePlan: cognito.FeaturePlan.ESSENTIALS,
      selfSignUpEnabled: true,
      signInAliases: { email: true },
      autoVerify: { email: true },
      standardAttributes: {
        email: { required: true, mutable: true },
      },
      accountRecovery: cognito.AccountRecovery.EMAIL_ONLY,
      removalPolicy: cdk.RemovalPolicy.RETAIN,
    });

    this.userPoolDomain = this.userPool.addDomain("ManagedLoginDomain", {
      cognitoDomain: { domainPrefix },
      managedLoginVersion: cognito.ManagedLoginVersion.NEWER_MANAGED_LOGIN,
    });

    new cognito.UserPoolIdentityProviderGoogle(this, "GoogleIdp", {
      userPool: this.userPool,
      clientId: props.googleClientId,
      clientSecretValue: cdk.SecretValue.ssmSecure(googleSecretParam, "1"),
      scopes: ["openid", "email", "profile"],
      attributeMapping: {
        email: cognito.ProviderAttribute.GOOGLE_EMAIL,
        givenName: cognito.ProviderAttribute.GOOGLE_GIVEN_NAME,
        familyName: cognito.ProviderAttribute.GOOGLE_FAMILY_NAME,
      },
    });

    new cognito.UserPoolIdentityProviderApple(this, "AppleIdp", {
      userPool: this.userPool,
      clientId: props.appleClientId,
      teamId: props.appleTeamId,
      keyId: props.appleKeyId,
      privateKeyValue: cdk.SecretValue.ssmSecure(applePrivateKeyParam, "1"),
      scopes: ["email", "name"],
      attributeMapping: {
        email: cognito.ProviderAttribute.APPLE_EMAIL,
        givenName: cognito.ProviderAttribute.APPLE_FIRST_NAME,
        familyName: cognito.ProviderAttribute.APPLE_LAST_NAME,
      },
    });

    this.userPoolClient = new cognito.UserPoolClient(this, "AndroidAppClient", {
      userPool: this.userPool,
      userPoolClientName: "mediaclub-android",
      // Public native client: authorization code + PKCE, no client secret.
      generateSecret: false,
      supportedIdentityProviders: [
        cognito.UserPoolClientIdentityProvider.GOOGLE,
        cognito.UserPoolClientIdentityProvider.APPLE,
      ],
      oAuth: {
        flows: { authorizationCodeGrant: true },
        scopes: [
          cognito.OAuthScope.OPENID,
          cognito.OAuthScope.EMAIL,
          cognito.OAuthScope.PROFILE,
        ],
        callbackUrls: [callbackUrl],
        logoutUrls: [logoutUrl],
        defaultRedirectUri: callbackUrl,
      },
      preventUserExistenceErrors: true,
      enableTokenRevocation: true,
    });

    this.httpApi = new apigwv2.HttpApi(this, "HttpApi", {
      apiName: "mediaclub-api",
    });

    const integration = new integrations.HttpLambdaIntegration("LambdaIntegration", this.apiFunction, {
      payloadFormatVersion: apigwv2.PayloadFormatVersion.VERSION_2_0,
    });

    const authorizer = new authorizers.HttpUserPoolAuthorizer("CognitoAuthorizer", this.userPool, {
      userPoolClients: [this.userPoolClient],
      authorizerName: "mediaclub-cognito",
      identitySource: ["$request.header.Authorization"],
    });

    const routes: Array<{ method: apigwv2.HttpMethod; path: string; id: string }> = [
      { method: apigwv2.HttpMethod.GET, path: "/clubs/{clubId}/library", id: "GetLibrary" },
      { method: apigwv2.HttpMethod.POST, path: "/clubs/{clubId}/books", id: "AddBook" },
      {
        method: apigwv2.HttpMethod.PUT,
        path: "/clubs/{clubId}/books/{bookId}/progress",
        id: "UpdateProgress",
      },
      {
        method: apigwv2.HttpMethod.POST,
        path: "/clubs/{clubId}/books/{bookId}/complete",
        id: "CompleteBook",
      },
    ];
    for (const route of routes) {
      this.httpApi.addRoutes({
        path: route.path,
        methods: [route.method],
        integration,
        authorizer,
      });
    }

    const cognitoDomainBaseUrl = `https://${domainPrefix}.auth.${this.region}.amazoncognito.com`;

    new cdk.CfnOutput(this, "ApiBaseUrl", { value: this.httpApi.apiEndpoint });
    new cdk.CfnOutput(this, "UserPoolId", { value: this.userPool.userPoolId });
    new cdk.CfnOutput(this, "UserPoolClientId", { value: this.userPoolClient.userPoolClientId });
    new cdk.CfnOutput(this, "CognitoDomain", { value: cognitoDomainBaseUrl });
    new cdk.CfnOutput(this, "CognitoDomainPrefix", { value: this.userPoolDomain.domainName });
    new cdk.CfnOutput(this, "LambdaFunctionName", { value: this.apiFunction.functionName });
    new cdk.CfnOutput(this, "TableName", { value: this.table.tableName });
    new cdk.CfnOutput(this, "Region", { value: this.region });
  }
}
