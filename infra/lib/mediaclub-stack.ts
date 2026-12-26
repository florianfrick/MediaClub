import * as fs from "fs";
import * as path from "path";
import * as cdk from "aws-cdk-lib";
import * as apigwv2 from "aws-cdk-lib/aws-apigatewayv2";
import * as authorizers from "aws-cdk-lib/aws-apigatewayv2-authorizers";
import * as integrations from "aws-cdk-lib/aws-apigatewayv2-integrations";
import * as cloudwatch from "aws-cdk-lib/aws-cloudwatch";
import * as cloudwatchActions from "aws-cdk-lib/aws-cloudwatch-actions";
import * as cognito from "aws-cdk-lib/aws-cognito";
import * as dynamodb from "aws-cdk-lib/aws-dynamodb";
import * as events from "aws-cdk-lib/aws-events";
import * as targets from "aws-cdk-lib/aws-events-targets";
import * as iam from "aws-cdk-lib/aws-iam";
import * as lambda from "aws-cdk-lib/aws-lambda";
import * as sns from "aws-cdk-lib/aws-sns";
import * as subscriptions from "aws-cdk-lib/aws-sns-subscriptions";
import * as ssm from "aws-cdk-lib/aws-ssm";
import { Construct } from "constructs";

export const DEFAULT_CALLBACK_URL = "com.flo.mediaclub://callback";
export const DEFAULT_GOOGLE_CLIENT_SECRET_PARAM = "/mediaclub/google/client-secret";
export const DEFAULT_APPLE_PRIVATE_KEY_PARAM = "/mediaclub/apple/private-key";
export const DEFAULT_HARDCOVER_API_TOKEN_PARAM = "/mediaclub/hardcover-api-token";
export const DEFAULT_TMDB_API_TOKEN_PARAM = "/mediaclub/tmdb-api-token";
export const DEFAULT_FIREBASE_SERVICE_ACCOUNT_PARAM =
  "/mediaclub/firebase/service-account";
export const DEFAULT_COGNITO_DOMAIN_PREFIX = "flo-mediaclub";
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
  for (const handler of [
    LAMBDA_HANDLER,
    "com.flo.mediaclub.backend.PushOutboxHandler",
    "com.flo.mediaclub.backend.ScheduledNotificationHandler",
  ]) {
    const handlerClass = `${handler.replace(/\./g, "/")}.class`;
    if (!fs.existsSync(path.join(assetPath, handlerClass))) {
      throw new Error(
        `Lambda asset at ${assetPath} is missing ${handlerClass} at its root. ` +
          "Run `:backend:buildLambdaArtifact` to stage unpacked classes; do not nest a zip.",
      );
    }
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

export interface MediaClubStackProps extends cdk.StackProps {
  /** Google OAuth web client id (not a secret; from CDK context/env). */
  readonly googleClientId: string;
  /**
   * Apple Services ID used for Sign in with Apple (not a secret; from CDK
   * context/env). Optional as a group with appleTeamId and appleKeyId: omit all
   * three for a Google-only deployment (see docs/ARCHITECTURE.md).
   */
  readonly appleClientId?: string;
  readonly appleTeamId?: string;
  readonly appleKeyId?: string;
  /** SSM SecureString parameter holding the Google OAuth client secret. */
  readonly googleClientSecretParamName?: string;
  /** SSM SecureString version of the Google client secret to configure. */
  readonly googleClientSecretVersion?: string;
  /** SSM SecureString parameter holding the Apple private key (.p8 contents). */
  readonly applePrivateKeyParamName?: string;
  /** SSM SecureString version of the Apple private key to configure. */
  readonly applePrivateKeyVersion?: string;
  /** SSM SecureString parameter name for HARDCOVER_API_TOKEN (referenced, never resolved). */
  readonly hardcoverApiTokenParamName?: string;
  /**
   * KMS key ARN protecting the Hardcover token SecureString. When omitted, the
   * default AWS-managed SSM key (`alias/aws/ssm`) is targeted in this account
   * and region via its alias condition.
   */
  readonly hardcoverApiTokenKmsKeyArn?: string;
  /** SSM SecureString parameter name for TMDB_API_TOKEN (referenced, never resolved). */
  readonly tmdbApiTokenParamName?: string;
  /** KMS key ARN protecting the TMDB token SecureString; defaults like Hardcover. */
  readonly tmdbApiTokenKmsKeyArn?: string;
  /** SSM SecureString parameter name for the Firebase service-account JSON. */
  readonly firebaseServiceAccountParamName?: string;
  /** KMS key ARN protecting the Firebase service-account SecureString. */
  readonly firebaseServiceAccountKmsKeyArn?: string;
  readonly cognitoDomainPrefix?: string;
  readonly callbackUrl?: string;
  readonly logoutUrl?: string;
  /** Directory containing mediaclub-backend.zip built by `:backend:buildLambdaArtifact`. */
  readonly lambdaAssetPath?: string;
  readonly tableName?: string;
  /** Optional email subscribed to the stack's operational alarms. */
  readonly alertEmail?: string;
}

/**
 * One stack for the books-only deployed slice: DynamoDB on-demand table,
 * Kotlin Lambda behind an API Gateway HTTP API with a Cognito JWT authorizer,
 * and a Cognito Essentials user pool with email/password sign-in (username and
 * email aliases), Google federation (Apple federation when the Apple IDs are
 * configured), and managed login. Secrets are SSM SecureString references only.
 */
export class MediaClubStack extends cdk.Stack {
  public readonly table: dynamodb.Table;
  public readonly apiFunction: lambda.Function;
  public readonly pushFunction: lambda.Function;
  public readonly sweepFunction: lambda.Function;
  public readonly httpApi: apigwv2.HttpApi;
  public readonly userPool: cognito.UserPool;
  public readonly userPoolClient: cognito.UserPoolClient;
  public readonly userPoolDomain: cognito.UserPoolDomain;

  constructor(scope: Construct, id: string, props: MediaClubStackProps) {
    super(scope, id, props);

    const appleValues = [props.appleClientId, props.appleTeamId, props.appleKeyId];
    const appleConfigured = appleValues.every((value) => value !== undefined);
    if (!appleConfigured && appleValues.some((value) => value !== undefined)) {
      throw new Error(
        "Apple IdP configuration is all-or-nothing: pass appleClientId, appleTeamId, " +
          "and appleKeyId, or omit all three for a Google-only deployment.",
      );
    }

    const callbackUrl = props.callbackUrl ?? DEFAULT_CALLBACK_URL;
    const logoutUrl = props.logoutUrl ?? callbackUrl;
    // Google's OAuth ID tokens carry the canonical `*.apps.googleusercontent.com`
    // audience even when the authorize request used the bare prefix. Cognito
    // compares the configured client id to that audience, so normalize here to
    // avoid "bad id_token aud" failures after Google sign-in.
    const trimmedGoogleClientId = props.googleClientId.trim();
    const googleClientId = trimmedGoogleClientId.endsWith(".apps.googleusercontent.com")
      ? trimmedGoogleClientId
      : `${trimmedGoogleClientId}.apps.googleusercontent.com`;
    const googleSecretParam =
      props.googleClientSecretParamName ?? DEFAULT_GOOGLE_CLIENT_SECRET_PARAM;
    const googleSecretVersion = props.googleClientSecretVersion ?? "1";
    const applePrivateKeyParam =
      props.applePrivateKeyParamName ?? DEFAULT_APPLE_PRIVATE_KEY_PARAM;
    const applePrivateKeyVersion = props.applePrivateKeyVersion ?? "1";
    const hardcoverTokenParam =
      props.hardcoverApiTokenParamName ?? DEFAULT_HARDCOVER_API_TOKEN_PARAM;
    const hardcoverTokenKmsKeyArn =
      props.hardcoverApiTokenKmsKeyArn ??
      this.formatArn({ service: "kms", resource: "key", resourceName: "*" });
    const tmdbTokenParam = props.tmdbApiTokenParamName ?? DEFAULT_TMDB_API_TOKEN_PARAM;
    const tmdbTokenKmsKeyArn =
      props.tmdbApiTokenKmsKeyArn ??
      this.formatArn({ service: "kms", resource: "key", resourceName: "*" });
    const firebaseServiceAccountParam =
      props.firebaseServiceAccountParamName ?? DEFAULT_FIREBASE_SERVICE_ACCOUNT_PARAM;
    const firebaseServiceAccountKmsKeyArn =
      props.firebaseServiceAccountKmsKeyArn ??
      this.formatArn({ service: "kms", resource: "key", resourceName: "*" });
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
    // TMDB_API_TOKEN is likewise only referenced by SSM parameter name.
    const tmdbParam = ssm.StringParameter.fromSecureStringParameterAttributes(
      this,
      "TmdbApiTokenParam",
      { parameterName: tmdbTokenParam, version: 1 },
    );
    // Firebase service-account JSON is only referenced by SSM parameter name.
    const firebaseParam = ssm.StringParameter.fromSecureStringParameterAttributes(
      this,
      "FirebaseServiceAccountParam",
      { parameterName: firebaseServiceAccountParam, version: 1 },
    );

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
        TMDB_API_TOKEN_PARAMETER: tmdbTokenParam,
        // DYNAMODB_ENDPOINT is intentionally absent in the deployed path.
      },
    });
    this.table.grantReadWriteData(this.apiFunction);
    hardcoverParam.grantRead(this.apiFunction);
    tmdbParam.grantRead(this.apiFunction);
    // The token is an SSM SecureString; decrypting it needs kms:Decrypt on the
    // SSM key, only via SSM. IAM does not resolve alias ARNs for kms:Decrypt, so
    // the default AWS-managed key is scoped to this account's keys with the
    // alias/aws/ssm kms:ResourceAliases condition.
    this.apiFunction.addToRolePolicy(
      new iam.PolicyStatement({
        actions: ["kms:Decrypt"],
        resources: [hardcoverTokenKmsKeyArn],
        conditions: {
          StringEquals: { "kms:ViaService": `ssm.${this.region}.amazonaws.com` },
          ...(props.hardcoverApiTokenKmsKeyArn
            ? {}
            : {
                "ForAnyValue:StringEquals": {
                  "kms:ResourceAliases": "alias/aws/ssm",
                },
              }),
        },
      }),
    );
    this.apiFunction.addToRolePolicy(
      new iam.PolicyStatement({
        actions: ["kms:Decrypt"],
        resources: [tmdbTokenKmsKeyArn],
        conditions: {
          StringEquals: { "kms:ViaService": `ssm.${this.region}.amazonaws.com` },
          ...(props.tmdbApiTokenKmsKeyArn
            ? {}
            : {
                "ForAnyValue:StringEquals": {
                  "kms:ResourceAliases": "alias/aws/ssm",
                },
              }),
        },
      }),
    );

    // Scheduled outbox worker: sends push notifications and retries failures.
    this.pushFunction = new lambda.Function(this, "PushOutboxHandler", {
      functionName: "mediaclub-push-outbox",
      runtime: lambda.Runtime.JAVA_21,
      handler: "com.flo.mediaclub.backend.PushOutboxHandler",
      code: lambda.Code.fromAsset(lambdaAssetPath),
      memorySize: 256,
      timeout: cdk.Duration.seconds(60),
      environment: {
        TABLE_NAME: this.table.tableName,
        MEDIACLUB_REGION: this.region,
        FIREBASE_SERVICE_ACCOUNT_PARAMETER: firebaseServiceAccountParam,
      },
    });
    this.table.grantReadWriteData(this.pushFunction);
    firebaseParam.grantRead(this.pushFunction);
    this.pushFunction.addToRolePolicy(
      new iam.PolicyStatement({
        actions: ["kms:Decrypt"],
        resources: [firebaseServiceAccountKmsKeyArn],
        conditions: {
          StringEquals: { "kms:ViaService": `ssm.${this.region}.amazonaws.com` },
          ...(props.firebaseServiceAccountKmsKeyArn
            ? {}
            : {
                "ForAnyValue:StringEquals": {
                  "kms:ResourceAliases": "alias/aws/ssm",
                },
              }),
        },
      }),
    );
    const pushSchedule = new events.Rule(this, "PushOutboxSchedule", {
      schedule: events.Schedule.rate(cdk.Duration.minutes(1)),
    });
    pushSchedule.addTarget(new targets.LambdaFunction(this.pushFunction));
    const alertsTopic = new sns.Topic(this, "AlertsTopic", {
      topicName: "mediaclub-alerts",
      displayName: "MediaClub alerts",
    });
    const alertEmail = props.alertEmail?.trim();
    if (alertEmail) {
      alertsTopic.addSubscription(new subscriptions.EmailSubscription(alertEmail));
    }
    const alarmAction = new cloudwatchActions.SnsAction(alertsTopic);
    const errorsAlarm = new cloudwatch.Alarm(this, "PushOutboxErrorsAlarm", {
      alarmDescription: "Push outbox worker failures; inspect CloudWatch logs for stack traces.",
      metric: this.pushFunction.metricErrors({ period: cdk.Duration.minutes(5) }),
      threshold: 1,
      evaluationPeriods: 1,
      treatMissingData: cloudwatch.TreatMissingData.NOT_BREACHING,
    });
    errorsAlarm.addAlarmAction(alarmAction);
    const permanentFailuresAlarm = new cloudwatch.Alarm(
      this,
      "PushOutboxPermanentFailuresAlarm",
      {
        alarmDescription:
          "Push notifications exhausted retries and were recorded in PUSH_FAILURE dead-letter rows.",
        metric: new cloudwatch.Metric({
          namespace: "MediaClub/Push",
          metricName: "PermanentFailures",
          dimensionsMap: { Service: "PushOutbox" },
          statistic: cloudwatch.Stats.SUM,
          period: cdk.Duration.minutes(5),
        }),
        threshold: 1,
        evaluationPeriods: 1,
        treatMissingData: cloudwatch.TreatMissingData.NOT_BREACHING,
      },
    );
    permanentFailuresAlarm.addAlarmAction(alarmAction);

    // Scheduled notification sweep: reminders, picker turns, and follow-ups.
    // Runs on its own 15-minute schedule so the minute outbox worker stays
    // dedicated to push delivery latency and the sweep never scans the table.
    this.sweepFunction = new lambda.Function(this, "ScheduledNotificationHandler", {
      functionName: "mediaclub-scheduled-notifications",
      runtime: lambda.Runtime.JAVA_21,
      handler: "com.flo.mediaclub.backend.ScheduledNotificationHandler",
      code: lambda.Code.fromAsset(lambdaAssetPath),
      memorySize: 256,
      timeout: cdk.Duration.seconds(60),
      environment: {
        TABLE_NAME: this.table.tableName,
        MEDIACLUB_REGION: this.region,
      },
    });
    this.table.grantReadWriteData(this.sweepFunction);
    const sweepSchedule = new events.Rule(this, "ScheduledNotificationSchedule", {
      schedule: events.Schedule.rate(cdk.Duration.minutes(15)),
    });
    sweepSchedule.addTarget(new targets.LambdaFunction(this.sweepFunction));
    const sweepErrorsAlarm = new cloudwatch.Alarm(this, "ScheduledNotificationErrorsAlarm", {
      alarmDescription:
        "Scheduled notification sweep failures; inspect CloudWatch logs for stack traces.",
      metric: this.sweepFunction.metricErrors({ period: cdk.Duration.minutes(15) }),
      threshold: 1,
      evaluationPeriods: 1,
      treatMissingData: cloudwatch.TreatMissingData.NOT_BREACHING,
    });
    sweepErrorsAlarm.addAlarmAction(alarmAction);

    new cdk.CfnOutput(this, "AlertsTopicArn", { value: alertsTopic.topicArn });

    // Construct id "UserPoolV2" (not "UserPool") is deliberate: it changes the
    // CloudFormation logical id so the alias-mode pool replaces the old
    // email-username pool. CloudFormation otherwise tries an in-place update,
    // which Cognito rejects for AliasAttributes. The old pool is removed from
    // the stack and kept by RemovalPolicy.RETAIN. See docs/ARCHITECTURE.md.
    this.userPool = new cognito.UserPool(this, "UserPoolV2", {
      userPoolName: "mediaclub-users",
      // Essentials is required for managed login and OIDC federation; Lite
      // lacks managed login branding and advanced federation features.
      featurePlan: cognito.FeaturePlan.ESSENTIALS,
      selfSignUpEnabled: true,
      // Alias mode: username stays the immutable internal id, while email and
      // preferred_username are sign-in aliases. Users sign in with either their
      // email or their chosen username. Alias attributes are immutable after
      // pool creation. See docs/ARCHITECTURE.md.
      signInAliases: { username: true, email: true, preferredUsername: true },
      // Usernames and email aliases are matched case-insensitively.
      signInCaseSensitive: false,
      autoVerify: { email: true },
      standardAttributes: {
        email: { required: true, mutable: true },
        preferredUsername: { required: false, mutable: true },
      },
      passwordPolicy: {
        minLength: 8,
        requireLowercase: true,
        requireUppercase: true,
        requireDigits: true,
        requireSymbols: false,
      },
      accountRecovery: cognito.AccountRecovery.EMAIL_ONLY,
      removalPolicy: cdk.RemovalPolicy.RETAIN,
    });

    this.userPoolDomain = this.userPool.addDomain("ManagedLoginDomain", {
      cognitoDomain: { domainPrefix },
      managedLoginVersion: cognito.ManagedLoginVersion.NEWER_MANAGED_LOGIN,
    });

    // CloudFormation cannot resolve SSM SecureString dynamic references inside
    // AWS::Cognito::UserPoolIdentityProvider ProviderDetails. One inline Node
    // Lambda backs the IdP custom resources (Google, and Apple when configured);
    // it reads the configured SecureString parameters with decryption and calls
    // the Cognito identity provider APIs at deploy time. The template carries
    // parameter names only. See docs/ARCHITECTURE.md.
    const idpConfigRole = new iam.Role(this, "IdpConfigRole", {
      assumedBy: new iam.ServicePrincipal("lambda.amazonaws.com"),
      description:
        "Deploy-time custom resource role: reads IdP secrets from SSM and configures Cognito identity providers",
    });
    idpConfigRole.addManagedPolicy(
      iam.ManagedPolicy.fromAwsManagedPolicyName("service-role/AWSLambdaBasicExecutionRole"),
    );
    idpConfigRole.addToPolicy(
      new iam.PolicyStatement({
        actions: ["ssm:GetParameter"],
        resources: (appleConfigured
          ? [googleSecretParam, applePrivateKeyParam]
          : [googleSecretParam]
        ).map((parameterName) =>
          this.formatArn({
            service: "ssm",
            resource: "parameter",
            resourceName: parameterName.replace(/^\//, ""),
          }),
        ),
      }),
    );
    idpConfigRole.addToPolicy(
      new iam.PolicyStatement({
        actions: ["kms:Decrypt"],
        resources: ["*"],
        conditions: {
          StringEquals: { "kms:ViaService": `ssm.${this.region}.amazonaws.com` },
        },
      }),
    );
    idpConfigRole.addToPolicy(
      new iam.PolicyStatement({
        actions: [
          "cognito-idp:CreateIdentityProvider",
          "cognito-idp:UpdateIdentityProvider",
          "cognito-idp:DeleteIdentityProvider",
        ],
        resources: [this.userPool.userPoolArn],
      }),
    );

    const idpConfigFunction = new lambda.Function(this, "IdpConfigFunction", {
      functionName: "mediaclub-idp-config",
      description:
        "CloudFormation custom resource: reads IdP secrets from SSM and configures Cognito identity providers",
      runtime: lambda.Runtime.NODEJS_22_X,
      handler: "index.handler",
      code: lambda.Code.fromInline(
        fs.readFileSync(path.join(__dirname, "idp-config-handler.js"), "utf8"),
      ),
      memorySize: 128,
      timeout: cdk.Duration.seconds(30),
      role: idpConfigRole,
    });

    const googleIdp = new cdk.CfnResource(this, "GoogleIdp", {
      type: "Custom::CognitoIdentityProvider",
      properties: {
        ServiceToken: idpConfigFunction.functionArn,
        ProviderName: "Google",
        ProviderType: "Google",
        UserPoolId: this.userPool.userPoolId,
        ClientId: googleClientId,
        SecretParameterName: googleSecretParam,
        SecretParameterVersion: googleSecretVersion,
        Scopes: "openid email profile",
        AttributeMapping: {
          email: "email",
          given_name: "given_name",
          family_name: "family_name",
        },
      },
    });

    const appleIdp = appleConfigured
      ? new cdk.CfnResource(this, "AppleIdp", {
          type: "Custom::CognitoIdentityProvider",
          properties: {
            ServiceToken: idpConfigFunction.functionArn,
            ProviderName: "SignInWithApple",
            ProviderType: "SignInWithApple",
            UserPoolId: this.userPool.userPoolId,
            ClientId: props.appleClientId,
            TeamId: props.appleTeamId,
            KeyId: props.appleKeyId,
            SecretParameterName: applePrivateKeyParam,
            SecretParameterVersion: applePrivateKeyVersion,
            Scopes: "email name",
            AttributeMapping: {
              email: "email",
              given_name: "firstName",
              family_name: "lastName",
            },
          },
        })
      : undefined;

    this.userPoolClient = new cognito.UserPoolClient(this, "AndroidAppClient", {
      userPool: this.userPool,
      userPoolClientName: "mediaclub-android",
      // Public native client: authorization code + PKCE, no client secret.
      generateSecret: false,
      supportedIdentityProviders: [
        // COGNITO is the user pool's own email/password sign-up and sign-in.
        cognito.UserPoolClientIdentityProvider.COGNITO,
        cognito.UserPoolClientIdentityProvider.GOOGLE,
        ...(appleIdp ? [cognito.UserPoolClientIdentityProvider.APPLE] : []),
      ],
      oAuth: {
        flows: { authorizationCodeGrant: true },
        scopes: [
          cognito.OAuthScope.OPENID,
          cognito.OAuthScope.EMAIL,
          cognito.OAuthScope.PROFILE,
          // Needed so the app's access token can call UpdateUserAttributes to
          // save preferred_username after the first sign-in.
          cognito.OAuthScope.COGNITO_ADMIN,
        ],
        callbackUrls: [callbackUrl],
        logoutUrls: [logoutUrl],
        defaultRedirectUri: callbackUrl,
      },
      preventUserExistenceErrors: true,
      enableTokenRevocation: true,
    });
    // The app client lists the provider names, so the providers must exist
    // before the client is created/updated.
    this.userPoolClient.node.addDependency(googleIdp);
    if (appleIdp) {
      this.userPoolClient.node.addDependency(appleIdp);
    }

    // Managed Login v2 requires a branding style assigned to the app client;
    // without one the hosted page answers "Login pages unavailable". New app
    // clients do not inherit the default style, so attach it explicitly.
    new cognito.CfnManagedLoginBranding(this, "ManagedLoginBranding", {
      userPoolId: this.userPool.userPoolId,
      clientId: this.userPoolClient.userPoolClientId,
      useCognitoProvidedValues: true,
    });

    this.httpApi = new apigwv2.HttpApi(this, "HttpApi", {
      apiName: "mediaclub-api",
    });

    const integration = new integrations.HttpLambdaIntegration("LambdaIntegration", this.apiFunction, {
      payloadFormatVersion: apigwv2.PayloadFormatVersion.VERSION_2_0,
      // One API-scoped invoke permission keeps the Lambda function policy well
      // under AWS's 20 KB limit as routes are added.
      scopePermissionToRoute: false,
    });

    const authorizer = new authorizers.HttpUserPoolAuthorizer("CognitoAuthorizer", this.userPool, {
      userPoolClients: [this.userPoolClient],
      authorizerName: "mediaclub-cognito",
      identitySource: ["$request.header.Authorization"],
    });

    const routes: Array<{
      method: apigwv2.HttpMethod;
      path: string;
      id: string;
      public?: boolean;
    }> = [
      { method: apigwv2.HttpMethod.GET, path: "/clubs", id: "ListClubs" },
      { method: apigwv2.HttpMethod.POST, path: "/clubs", id: "CreateClub" },
      { method: apigwv2.HttpMethod.GET, path: "/notifications", id: "ListNotifications" },
      {
        method: apigwv2.HttpMethod.GET,
        path: "/notifications/preferences",
        id: "GetNotificationPreferences",
      },
      {
        method: apigwv2.HttpMethod.PUT,
        path: "/notifications/preferences",
        id: "UpdateNotificationPreferences",
      },
      {
        method: apigwv2.HttpMethod.PUT,
        path: "/notifications/{notificationId}/read",
        id: "MarkNotificationRead",
      },
      {
        method: apigwv2.HttpMethod.POST,
        path: "/notifications/read-all",
        id: "MarkAllNotificationsRead",
      },
      {
        method: apigwv2.HttpMethod.POST,
        path: "/notifications/read-item",
        id: "MarkItemNotificationsRead",
      },
      {
        method: apigwv2.HttpMethod.POST,
        path: "/notifications/device-tokens",
        id: "RegisterDeviceToken",
      },
      {
        method: apigwv2.HttpMethod.POST,
        path: "/notifications/device-tokens/remove",
        id: "UnregisterDeviceToken",
      },
      {
        method: apigwv2.HttpMethod.PUT,
        path: "/clubs/{clubId}/privacy",
        id: "UpdateClubPrivacy",
      },
      {
        method: apigwv2.HttpMethod.PUT,
        path: "/clubs/{clubId}/permissions",
        id: "UpdateClubPermissions",
      },
      {
        method: apigwv2.HttpMethod.PUT,
        path: "/clubs/{clubId}/owner",
        id: "TransferOwner",
      },
      {
        method: apigwv2.HttpMethod.GET,
        path: "/clubs/{clubId}/join-requests",
        id: "ListJoinRequests",
      },
      {
        method: apigwv2.HttpMethod.POST,
        path: "/clubs/{clubId}/join-requests/{userId}/approve",
        id: "ApproveJoinRequest",
      },
      {
        method: apigwv2.HttpMethod.POST,
        path: "/clubs/{clubId}/join-requests/{userId}/reject",
        id: "RejectJoinRequest",
      },
      {
        method: apigwv2.HttpMethod.GET,
        path: "/public/invites/{code}",
        id: "GetPublicInvite",
        public: true,
      },
      { method: apigwv2.HttpMethod.POST, path: "/clubs/join", id: "JoinClub" },
      { method: apigwv2.HttpMethod.GET, path: "/me/library", id: "GetPersonalLibrary" },
      { method: apigwv2.HttpMethod.POST, path: "/me/items/{mediaId}/revoke", id: "RevokePersonalItem" },
      { method: apigwv2.HttpMethod.POST, path: "/me/items/{mediaId}/share", id: "SharePersonalItem" },
      { method: apigwv2.HttpMethod.POST, path: "/me/clear", id: "ClearPersonalData" },
      { method: apigwv2.HttpMethod.POST, path: "/me/books", id: "AddPersonalBook" },
      { method: apigwv2.HttpMethod.POST, path: "/me/media", id: "AddPersonalMedia" },
      { method: apigwv2.HttpMethod.PUT, path: "/me/items/{mediaId}/progress", id: "UpdatePersonalProgress" },
      { method: apigwv2.HttpMethod.POST, path: "/me/items/{mediaId}/complete", id: "CompletePersonalItem" },
      { method: apigwv2.HttpMethod.PUT, path: "/me/items/{mediaId}/rating", id: "UpdatePersonalRating" },
      { method: apigwv2.HttpMethod.PUT, path: "/me/items/{mediaId}/liked", id: "SetPersonalLiked" },
      { method: apigwv2.HttpMethod.PUT, path: "/me/items/{mediaId}/hidden", id: "SetPersonalHidden" },
      { method: apigwv2.HttpMethod.PUT, path: "/me/items/{mediaId}/skipped", id: "SetPersonalSkipped" },
      { method: apigwv2.HttpMethod.GET, path: "/clubs/{clubId}/library", id: "GetLibrary" },
      { method: apigwv2.HttpMethod.GET, path: "/books/search", id: "SearchBooks" },
      { method: apigwv2.HttpMethod.GET, path: "/media/search", id: "SearchMedia" },
      { method: apigwv2.HttpMethod.POST, path: "/clubs/{clubId}/books", id: "AddBook" },
      { method: apigwv2.HttpMethod.POST, path: "/clubs/{clubId}/media", id: "AddMedia" },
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
      {
        method: apigwv2.HttpMethod.POST,
        path: "/clubs/{clubId}/books/{bookId}/complete-before-joining",
        id: "CompleteBookBeforeJoining",
      },
      {
        method: apigwv2.HttpMethod.DELETE,
        path: "/clubs/{clubId}/books/{bookId}",
        id: "DeleteUntouchedItem",
      },
      {
        method: apigwv2.HttpMethod.PUT,
        path: "/clubs/{clubId}/books/{bookId}/rating",
        id: "UpdateRating",
      },
      {
        method: apigwv2.HttpMethod.PUT,
        path: "/clubs/{clubId}/books/{bookId}/liked",
        id: "SetLiked",
      },
      {
        method: apigwv2.HttpMethod.PUT,
        path: "/clubs/{clubId}/books/{bookId}/hidden",
        id: "SetBookHidden",
      },
      {
        method: apigwv2.HttpMethod.PUT,
        path: "/clubs/{clubId}/books/{bookId}/skipped",
        id: "SetBookSkipped",
      },
      { method: apigwv2.HttpMethod.POST, path: "/clubs/{clubId}/questions", id: "CreateQuestion" },
      {
        method: apigwv2.HttpMethod.PUT,
        path: "/clubs/{clubId}/questions/{questionId}",
        id: "UpdateQuestion",
      },
      {
        method: apigwv2.HttpMethod.PUT,
        path: "/clubs/{clubId}/books/{bookId}/answers",
        id: "SetAnswers",
      },
      {
        method: apigwv2.HttpMethod.PUT,
        path: "/clubs/{clubId}/books/{bookId}/answers/{questionId}",
        id: "SetAnswer",
      },
      { method: apigwv2.HttpMethod.POST, path: "/clubs/{clubId}/invites", id: "CreateInvite" },
      { method: apigwv2.HttpMethod.POST, path: "/clubs/{clubId}/leave", id: "LeaveClub" },
      { method: apigwv2.HttpMethod.GET, path: "/clubs/{clubId}/meetings", id: "ListMeetings" },
      { method: apigwv2.HttpMethod.POST, path: "/clubs/{clubId}/meetings", id: "CreateMeeting" },
      {
        method: apigwv2.HttpMethod.PUT,
        path: "/clubs/{clubId}/meetings/{meetingId}",
        id: "UpdateMeeting",
      },
      {
        method: apigwv2.HttpMethod.POST,
        path: "/clubs/{clubId}/meetings/{meetingId}/cancel",
        id: "CancelMeeting",
      },
      {
        method: apigwv2.HttpMethod.PUT,
        path: "/clubs/{clubId}/meetings/{meetingId}/rsvp",
        id: "SetRsvp",
      },
      { method: apigwv2.HttpMethod.POST, path: "/clubs/{clubId}/series", id: "CreateSeries" },
      {
        method: apigwv2.HttpMethod.PUT,
        path: "/clubs/{clubId}/series/{seriesId}",
        id: "UpdateSeries",
      },
      {
        method: apigwv2.HttpMethod.DELETE,
        path: "/clubs/{clubId}/series/{seriesId}",
        id: "DeleteSeries",
      },
      { method: apigwv2.HttpMethod.GET, path: "/clubs/{clubId}/proposals", id: "ListProposals" },
      { method: apigwv2.HttpMethod.POST, path: "/clubs/{clubId}/proposals", id: "CreateProposal" },
      {
        method: apigwv2.HttpMethod.POST,
        path: "/clubs/{clubId}/proposals/{proposalId}/approve",
        id: "ApproveProposal",
      },
      {
        method: apigwv2.HttpMethod.POST,
        path: "/clubs/{clubId}/proposals/{proposalId}/reject",
        id: "RejectProposal",
      },
      {
        method: apigwv2.HttpMethod.POST,
        path: "/clubs/{clubId}/proposals/{proposalId}/cancel",
        id: "CancelProposal",
      },
    ];
    for (const route of routes) {
      if (route.public) {
        this.httpApi.addRoutes({
          path: route.path,
          methods: [route.method],
          integration,
        });
      } else {
        this.httpApi.addRoutes({
          path: route.path,
          methods: [route.method],
          integration,
          authorizer,
        });
      }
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
