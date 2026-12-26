import * as fs from "fs";
import * as os from "os";
import * as path from "path";
import * as cdk from "aws-cdk-lib";
import { Match, Template } from "aws-cdk-lib/assertions";
import { MediaClubStack } from "../lib/mediaclub-stack";

/**
 * Assertion tests only need a structurally valid Lambda asset directory.
 * Keep them independent of a local Gradle build; the dedicated asset-layout
 * test below still checks the real `backend/build/lambda` output.
 */
const fixtureLambdaAssetPath = fs.mkdtempSync(
  path.join(os.tmpdir(), "mediaclub-lambda-asset-"),
);

beforeAll(() => {
  const classesDir = path.join(fixtureLambdaAssetPath, "com", "flo", "mediaclub", "backend");
  fs.mkdirSync(classesDir, { recursive: true });
  fs.writeFileSync(path.join(classesDir, "ApiGatewayHandler.class"), "");
  fs.writeFileSync(path.join(classesDir, "PushOutboxHandler.class"), "");
  fs.writeFileSync(path.join(classesDir, "ScheduledNotificationHandler.class"), "");
  const libDir = path.join(fixtureLambdaAssetPath, "lib");
  fs.mkdirSync(libDir, { recursive: true });
  fs.writeFileSync(path.join(libDir, "fixture.jar"), "");
});

afterAll(() => {
  fs.rmSync(fixtureLambdaAssetPath, { recursive: true, force: true });
});

function synthStack(
  options: {
    apple?: boolean;
    googleClientId?: string;
    hardcoverApiTokenKmsKeyArn?: string;
    tmdbApiTokenKmsKeyArn?: string;
    firebaseServiceAccountParamName?: string;
    firebaseServiceAccountKmsKeyArn?: string;
    googleClientSecretVersion?: string;
    applePrivateKeyVersion?: string;
    alertEmail?: string;
  } = {},
): { stack: MediaClubStack; template: Template } {
  const app = new cdk.App();
  const appleProps =
    options.apple === false
      ? {}
      : {
          appleClientId: "com.flo.mediaclub.service",
          appleTeamId: "TEAM123456",
          appleKeyId: "KEY1234567",
        };
  const stack = new MediaClubStack(app, "TestMediaClubStack", {
    env: { account: "123456789012", region: "us-east-1" },
    googleClientId: options.googleClientId ?? "google-client-id.apps.googleusercontent.com",
    ...appleProps,
    cognitoDomainPrefix: "mediaclub-test-domain",
    callbackUrl: "com.flo.mediaclub://callback",
    tableName: "MediaClub",
    lambdaAssetPath: fixtureLambdaAssetPath,
    hardcoverApiTokenKmsKeyArn: options.hardcoverApiTokenKmsKeyArn,
    tmdbApiTokenKmsKeyArn: options.tmdbApiTokenKmsKeyArn,
    firebaseServiceAccountParamName: options.firebaseServiceAccountParamName,
    firebaseServiceAccountKmsKeyArn: options.firebaseServiceAccountKmsKeyArn,
    googleClientSecretVersion: options.googleClientSecretVersion,
    applePrivateKeyVersion: options.applePrivateKeyVersion,
    alertEmail: options.alertEmail,
  });
  return { stack, template: Template.fromStack(stack) };
}

function apiHandlerFunction(template: Template): any {
  const functions = template.findResources("AWS::Lambda::Function");
  const entry = Object.entries(functions).find(
    ([, fn]: [string, any]) => fn.Properties.Handler === "com.flo.mediaclub.backend.ApiGatewayHandler",
  );
  if (!entry) throw new Error("API Lambda function not found in template");
  return entry[1].Properties;
}

function pushHandlerEntry(template: Template): [string, any] {
  const functions = template.findResources("AWS::Lambda::Function");
  const entry = Object.entries(functions).find(
    ([, fn]: [string, any]) =>
      fn.Properties.Handler === "com.flo.mediaclub.backend.PushOutboxHandler",
  ) as [string, any] | undefined;
  if (!entry) throw new Error("Push outbox Lambda function not found in template");
  return entry;
}

function sweepHandlerEntry(template: Template): [string, any] {
  const functions = template.findResources("AWS::Lambda::Function");
  const entry = Object.entries(functions).find(
    ([, fn]: [string, any]) =>
      fn.Properties.Handler === "com.flo.mediaclub.backend.ScheduledNotificationHandler",
  ) as [string, any] | undefined;
  if (!entry) throw new Error("Scheduled notification Lambda function not found in template");
  return entry;
}

function roleLogicalIdOf(fn: any): string {
  const role = fn.Role;
  if (role && Array.isArray(role["Fn::GetAtt"])) return role["Fn::GetAtt"][0];
  if (role && typeof role.Ref === "string") return role.Ref;
  throw new Error("Lambda role reference not found");
}

function attachedPolicyStatements(template: Template, roleLogicalId: string): any[] {
  const policies = template.findResources("AWS::IAM::Policy");
  return Object.values(policies)
    .filter((policy: any) =>
      (policy.Properties.Roles ?? []).some(
        (role: any) => role.Ref === roleLogicalId || role === roleLogicalId,
      ),
    )
    .flatMap((policy: any) => policy.Properties.PolicyDocument.Statement);
}

describe("MediaClubStack", () => {
  test("DynamoDB table is on-demand with PK/SK string keys", () => {
    const { template } = synthStack();
    template.hasResourceProperties("AWS::DynamoDB::Table", {
      TableName: "MediaClub",
      BillingMode: "PAY_PER_REQUEST",
      KeySchema: [
        { AttributeName: "PK", KeyType: "HASH" },
        { AttributeName: "SK", KeyType: "RANGE" },
      ],
      AttributeDefinitions: [
        { AttributeName: "PK", AttributeType: "S" },
        { AttributeName: "SK", AttributeType: "S" },
      ],
    });
  });

  test("Lambda uses the backend handler, Java runtime, and deployed env", () => {
    const { template } = synthStack();
    template.hasResourceProperties("AWS::Lambda::Function", {
      Handler: "com.flo.mediaclub.backend.ApiGatewayHandler",
      Runtime: "java21",
      Environment: {
        Variables: Match.objectLike({
          TABLE_NAME: Match.anyValue(),
          MEDIACLUB_REGION: "us-east-1",
          HARDCOVER_API_TOKEN_PARAMETER: "/mediaclub/hardcover-api-token",
          TMDB_API_TOKEN_PARAMETER: "/mediaclub/tmdb-api-token",
        }),
      },
    });
    const fn = apiHandlerFunction(template);
    expect(fn.Environment.Variables).toMatchObject({
      MEDIACLUB_REGION: "us-east-1",
      HARDCOVER_API_TOKEN_PARAMETER: "/mediaclub/hardcover-api-token",
      TMDB_API_TOKEN_PARAMETER: "/mediaclub/tmdb-api-token",
    });
    expect(fn.Environment.Variables).not.toHaveProperty("DYNAMODB_ENDPOINT");
    expect(fn.Code).toBeDefined();
  });

  test("API Lambda role can read Hardcover token SSM parameter and decrypt only via SSM", () => {
    const { template } = synthStack();
    const fn = apiHandlerFunction(template);
    const statements = attachedPolicyStatements(template, roleLogicalIdOf(fn));

    const ssm = statements.find(
      (statement: any) =>
        JSON.stringify(statement.Action).includes("ssm:GetParameter") &&
        JSON.stringify(statement).includes("mediaclub/hardcover-api-token"),
    );
    expect(ssm).toBeDefined();
    expect(ssm.Effect).toBe("Allow");
    expect(JSON.stringify(ssm.Resource)).toContain("mediaclub/hardcover-api-token");

    const kms = statements.find((statement: any) =>
      JSON.stringify(statement.Action).includes("kms:Decrypt"),
    );
    expect(kms).toBeDefined();
    expect(kms.Effect).toBe("Allow");
    expect(kms.Resource).not.toBe("*");
    expect(JSON.stringify(kms.Resource)).toContain(":key/*");
    expect(JSON.stringify(kms.Resource)).not.toContain(":alias/");
    expect(JSON.stringify(kms.Condition)).toContain("kms:ViaService");
    expect(JSON.stringify(kms.Condition)).toContain("ssm.us-east-1.amazonaws.com");
    expect(JSON.stringify(kms.Condition)).toContain("kms:ResourceAliases");
    expect(JSON.stringify(kms.Condition)).toContain("alias/aws/ssm");
  });

  test("API Lambda role can read TMDB token SSM parameter and decrypt only via SSM", () => {
    const { template } = synthStack();
    const fn = apiHandlerFunction(template);
    const statements = attachedPolicyStatements(template, roleLogicalIdOf(fn));

    const ssm = statements.find(
      (statement: any) =>
        JSON.stringify(statement.Action).includes("ssm:GetParameter") &&
        JSON.stringify(statement).includes("mediaclub/tmdb-api-token"),
    );
    expect(ssm).toBeDefined();
    expect(ssm.Effect).toBe("Allow");
    expect(JSON.stringify(ssm.Resource)).toContain("mediaclub/tmdb-api-token");

    const kmsStatements = statements.filter((statement: any) =>
      JSON.stringify(statement.Action).includes("kms:Decrypt"),
    );
    expect(kmsStatements.length).toBeGreaterThanOrEqual(1);
    for (const kms of kmsStatements) {
      expect(kms.Effect).toBe("Allow");
      expect(kms.Resource).not.toBe("*");
      expect(JSON.stringify(kms.Resource)).toContain(":key/*");
      expect(JSON.stringify(kms.Resource)).not.toContain(":alias/");
      expect(JSON.stringify(kms.Condition)).toContain("kms:ViaService");
      expect(JSON.stringify(kms.Condition)).toContain("ssm.us-east-1.amazonaws.com");
      expect(JSON.stringify(kms.Condition)).toContain("kms:ResourceAliases");
      expect(JSON.stringify(kms.Condition)).toContain("alias/aws/ssm");
    }
  });

  test("Hardcover token KMS decrypt resource can target an explicit key ARN", () => {
    const keyArn = "arn:aws:kms:us-east-1:123456789012:key/1234abcd-12ab-34cd-56ef-1234567890ab";
    const { template } = synthStack({ hardcoverApiTokenKmsKeyArn: keyArn });
    const statements = attachedPolicyStatements(
      template,
      roleLogicalIdOf(apiHandlerFunction(template)),
    );
    const kms = statements.find((statement: any) =>
      JSON.stringify(statement.Action).includes("kms:Decrypt"),
    );
    expect(kms).toBeDefined();
    expect(kms.Resource).toBe(keyArn);
    expect(JSON.stringify(kms.Condition)).toContain("kms:ViaService");
    expect(JSON.stringify(kms.Condition)).not.toContain("kms:ResourceAliases");
  });

  test("TMDB token KMS decrypt resource can target an explicit key ARN", () => {
    const keyArn = "arn:aws:kms:us-east-1:123456789012:key/abcd1234-12ab-34cd-56ef-1234567890ab";
    const { template } = synthStack({ tmdbApiTokenKmsKeyArn: keyArn });
    const statements = attachedPolicyStatements(
      template,
      roleLogicalIdOf(apiHandlerFunction(template)),
    );
    const kms = statements.find(
      (statement: any) =>
        JSON.stringify(statement.Action).includes("kms:Decrypt") &&
        JSON.stringify(statement.Resource).includes(keyArn),
    );
    expect(kms).toBeDefined();
    expect(kms.Resource).toBe(keyArn);
    expect(JSON.stringify(kms.Condition)).toContain("kms:ViaService");
    expect(JSON.stringify(kms.Condition)).not.toContain("kms:ResourceAliases");
  });

  test("HTTP API has sixty-one JWT-authorized routes, one public route, and a 2.0 Lambda integration", () => {
    const { template } = synthStack();
    template.hasResourceProperties("AWS::ApiGatewayV2::Api", {
      ProtocolType: "HTTP",
    });
    template.resourceCountIs("AWS::ApiGatewayV2::Authorizer", 1);
    template.hasResourceProperties("AWS::ApiGatewayV2::Authorizer", {
      AuthorizerType: "JWT",
      Name: "mediaclub-cognito",
      IdentitySource: ["$request.header.Authorization"],
      JwtConfiguration: Match.objectLike({
        Audience: Match.anyValue(),
        Issuer: Match.anyValue(),
      }),
    });
    template.hasResourceProperties("AWS::ApiGatewayV2::Integration", {
      IntegrationType: "AWS_PROXY",
      IntegrationUri: Match.anyValue(),
      PayloadFormatVersion: "2.0",
    });

    const routes = template.findResources("AWS::ApiGatewayV2::Route");
    const routeProps = Object.values(routes).map((r: any) => r.Properties);
    const keys = routeProps.map((p: any) => p.RouteKey).sort();
    expect(keys).toEqual(
      [
        "GET /clubs",
        "POST /clubs",
        "GET /notifications",
        "GET /notifications/preferences",
        "PUT /notifications/preferences",
        "PUT /notifications/{notificationId}/read",
        "POST /notifications/read-all",
        "POST /notifications/read-item",
        "POST /notifications/device-tokens",
        "POST /notifications/device-tokens/remove",
        "PUT /clubs/{clubId}/privacy",
        "PUT /clubs/{clubId}/permissions",
        "PUT /clubs/{clubId}/owner",
        "GET /clubs/{clubId}/join-requests",
        "POST /clubs/{clubId}/join-requests/{userId}/approve",
        "POST /clubs/{clubId}/join-requests/{userId}/reject",
        "GET /public/invites/{code}",
        "POST /clubs/join",
        "GET /me/library",
        "POST /me/items/{mediaId}/revoke",
        "POST /me/items/{mediaId}/share",
        "POST /me/clear",
        "POST /me/books",
        "POST /me/media",
        "PUT /me/items/{mediaId}/progress",
        "POST /me/items/{mediaId}/complete",
        "PUT /me/items/{mediaId}/rating",
        "PUT /me/items/{mediaId}/liked",
        "PUT /me/items/{mediaId}/hidden",
        "PUT /me/items/{mediaId}/skipped",
        "GET /clubs/{clubId}/library",
        "GET /books/search",
        "GET /media/search",
        "POST /clubs/{clubId}/books",
        "POST /clubs/{clubId}/media",
        "PUT /clubs/{clubId}/books/{bookId}/progress",
        "POST /clubs/{clubId}/books/{bookId}/complete",
        "POST /clubs/{clubId}/books/{bookId}/complete-before-joining",
        "DELETE /clubs/{clubId}/books/{bookId}",
        "PUT /clubs/{clubId}/books/{bookId}/rating",
        "PUT /clubs/{clubId}/books/{bookId}/liked",
        "PUT /clubs/{clubId}/books/{bookId}/hidden",
        "PUT /clubs/{clubId}/books/{bookId}/skipped",
        "POST /clubs/{clubId}/questions",
        "PUT /clubs/{clubId}/questions/{questionId}",
        "PUT /clubs/{clubId}/books/{bookId}/answers",
        "PUT /clubs/{clubId}/books/{bookId}/answers/{questionId}",
        "POST /clubs/{clubId}/invites",
        "POST /clubs/{clubId}/leave",
        "GET /clubs/{clubId}/meetings",
        "POST /clubs/{clubId}/meetings",
        "PUT /clubs/{clubId}/meetings/{meetingId}",
        "POST /clubs/{clubId}/meetings/{meetingId}/cancel",
        "PUT /clubs/{clubId}/meetings/{meetingId}/rsvp",
        "POST /clubs/{clubId}/series",
        "PUT /clubs/{clubId}/series/{seriesId}",
        "DELETE /clubs/{clubId}/series/{seriesId}",
        "GET /clubs/{clubId}/proposals",
        "POST /clubs/{clubId}/proposals",
        "POST /clubs/{clubId}/proposals/{proposalId}/approve",
        "POST /clubs/{clubId}/proposals/{proposalId}/reject",
        "POST /clubs/{clubId}/proposals/{proposalId}/cancel",
      ].sort(),
    );
    for (const props of routeProps) {
      expect(JSON.stringify(props.Target)).toContain("integrations/");
      if (props.RouteKey === "GET /public/invites/{code}") {
        expect(props.AuthorizationType).toBe("NONE");
        expect(props.AuthorizerId).toBeUndefined();
      } else {
        expect(props.AuthorizationType).toBe("JWT");
        expect(props.AuthorizerId).toBeDefined();
      }
    }
    template.resourceCountIs("AWS::ApiGatewayV2::Route", 62);

    const apiPermissions = Object.values(template.findResources("AWS::Lambda::Permission"))
      .map((permission: any) => permission.Properties)
      .filter(
        (props: any) =>
          props.Principal === "apigateway.amazonaws.com" &&
          JSON.stringify(props.SourceArn).includes("execute-api"),
      );
    expect(apiPermissions).toHaveLength(1);
    expect(JSON.stringify(apiPermissions[0].SourceArn)).toContain("/*/*/*");
  });

  test("Cognito user pool is Essentials with managed login and deploy-time IdP custom resources", () => {
    const { template } = synthStack();
    template.hasResourceProperties("AWS::Cognito::UserPool", {
      UserPoolName: "mediaclub-users",
      UserPoolTier: "ESSENTIALS",
    });

    template.hasResourceProperties("AWS::Cognito::UserPool", {
      AliasAttributes: ["email", "preferred_username"],
      AutoVerifiedAttributes: ["email"],
      UsernameConfiguration: { CaseSensitive: false },
      Policies: {
        PasswordPolicy: {
          MinimumLength: 8,
          RequireLowercase: true,
          RequireUppercase: true,
          RequireNumbers: true,
          RequireSymbols: false,
        },
      },
    });
    const pools = template.findResources("AWS::Cognito::UserPool");
    const pool = Object.values(pools)[0].Properties;
    expect(pool.UsernameAttributes).toBeUndefined();
    expect(pool.AdminCreateUserConfig?.AllowAdminCreateUserOnly).toBe(false);
    const schema = pool.Schema as Array<{ Name: string; Required?: boolean; Mutable?: boolean }>;
    const email = schema.find((attribute) => attribute.Name === "email");
    const preferredUsername = schema.find((attribute) => attribute.Name === "preferred_username");
    expect(email).toEqual(expect.objectContaining({ Required: true, Mutable: true }));
    expect(preferredUsername).toEqual(expect.objectContaining({ Required: false, Mutable: true }));

    template.hasResourceProperties("AWS::Cognito::UserPoolDomain", {
      Domain: "mediaclub-test-domain",
      ManagedLoginVersion: 2,
    });

    template.resourceCountIs("AWS::Cognito::UserPoolIdentityProvider", 0);
    const providers = template.findResources("Custom::CognitoIdentityProvider");
    const resources = Object.values(providers) as any[];
    expect(resources).toHaveLength(2);
    const google = resources.find((r) => r.Properties.ProviderType === "Google")!.Properties;
    const apple = resources.find((r) => r.Properties.ProviderType === "SignInWithApple")!.Properties;

    expect(google.ProviderName).toBe("Google");
    expect(google.ClientId).toBe("google-client-id.apps.googleusercontent.com");
    expect(google.SecretParameterName).toBe("/mediaclub/google/client-secret");
    expect(google.SecretParameterVersion).toBe("1");
    expect(google.Scopes).toBe("openid email profile");
    expect(google.AttributeMapping).toEqual({
      email: "email",
      given_name: "given_name",
      family_name: "family_name",
    });
    expect(google.UserPoolId).toBeDefined();
    expect(google.ServiceToken).toBeDefined();

    expect(apple.ProviderName).toBe("SignInWithApple");
    expect(apple.ClientId).toBe("com.flo.mediaclub.service");
    expect(apple.TeamId).toBe("TEAM123456");
    expect(apple.KeyId).toBe("KEY1234567");
    expect(apple.SecretParameterName).toBe("/mediaclub/apple/private-key");
    expect(apple.SecretParameterVersion).toBe("1");
    expect(apple.Scopes).toBe("email name");
    expect(apple.AttributeMapping).toEqual({
      email: "email",
      given_name: "firstName",
      family_name: "lastName",
    });

    for (const props of [google, apple]) {
      const keys = Object.keys(props);
      expect(keys).not.toContain("ClientSecret");
      expect(keys).not.toContain("PrivateKey");
      expect(keys).not.toContain("client_secret");
      expect(keys).not.toContain("private_key");
    }

    const templateJson = JSON.stringify(template.toJSON());
    expect(templateJson).not.toContain("resolve:ssm-secure");
    expect(templateJson).not.toContain("{{resolve:");
  });

  test("normalizes a bare Google client id to the canonical audience suffix", () => {
    const { template } = synthStack({
      googleClientId: "448786220138-ogbgphckr04vg5i29rpq7cdp4plum3kf",
    });
    const providers = template.findResources("Custom::CognitoIdentityProvider");
    const resources = Object.values(providers) as any[];
    const google = resources.find((r) => r.Properties.ProviderType === "Google")!.Properties;
    expect(google.ClientId).toBe(
      "448786220138-ogbgphckr04vg5i29rpq7cdp4plum3kf.apps.googleusercontent.com",
    );
  });

  test("IdP secret parameter versions flow through to the custom resources", () => {
    const { template } = synthStack({
      googleClientSecretVersion: "2",
      applePrivateKeyVersion: "7",
    });
    const providers = template.findResources("Custom::CognitoIdentityProvider");
    const resources = Object.values(providers) as any[];
    const google = resources.find((r) => r.Properties.ProviderType === "Google")!.Properties;
    const apple = resources.find((r) => r.Properties.ProviderType === "SignInWithApple")!.Properties;
    expect(google.SecretParameterVersion).toBe("2");
    expect(apple.SecretParameterVersion).toBe("7");
  });

  test("IdP custom resources share one inline Node Lambda with a scoped IAM role", () => {
    const { template } = synthStack();
    const functions = template.findResources("AWS::Lambda::Function");
    expect(Object.keys(functions)).toHaveLength(4);
    const idpFnEntry = Object.entries(functions).find(
      ([, f]: [string, any]) => f.Properties.FunctionName === "mediaclub-idp-config",
    ) as [string, any];
    expect(idpFnEntry).toBeDefined();
    const [idpFnLogicalId, idpFn] = idpFnEntry;
    expect(idpFn).toBeDefined();
    expect(idpFn.Properties.Runtime).toBe("nodejs22.x");
    expect(idpFn.Properties.Handler).toBe("index.handler");
    expect(idpFn.Properties.Code.ZipFile).toContain("WithDecryption");
    expect(idpFn.Properties.Code.ZipFile).toContain("CreateIdentityProviderCommand");
    expect(idpFn.Properties.Code.ZipFile).not.toContain("resolve:ssm-secure");

    const providers = template.findResources("Custom::CognitoIdentityProvider");
    const tokens = Object.values(providers).map((r: any) => r.Properties.ServiceToken);
    expect(tokens).toHaveLength(2);
    expect(tokens[0]).toEqual(tokens[1]);
    expect(tokens[0]).toEqual({ "Fn::GetAtt": [idpFnLogicalId, "Arn"] });

    const statements = attachedPolicyStatements(template, roleLogicalIdOf(idpFn.Properties));

    const ssmStatement = statements.find(
      (statement: any) =>
        JSON.stringify(statement.Action).includes("ssm:GetParameter") &&
        JSON.stringify(statement).includes("mediaclub/google/client-secret"),
    );
    expect(ssmStatement).toBeDefined();
    const ssmJson = JSON.stringify(ssmStatement);
    expect(ssmJson).toContain("mediaclub/apple/private-key");
    expect(ssmJson).not.toContain("hardcover");
    expect(ssmStatement.Resource).not.toBe("*");

    const kmsStatement = statements.find((statement: any) =>
      JSON.stringify(statement.Action).includes("kms:Decrypt"),
    );
    expect(kmsStatement).toBeDefined();
    expect(JSON.stringify(kmsStatement.Condition)).toContain("kms:ViaService");
    expect(JSON.stringify(kmsStatement.Condition)).toContain("ssm.us-east-1.amazonaws.com");

    const cognitoStatement = statements.find((statement: any) =>
      JSON.stringify(statement.Action).includes("cognito-idp:CreateIdentityProvider"),
    );
    expect(cognitoStatement).toBeDefined();
    const actions = (
      Array.isArray(cognitoStatement.Action)
        ? cognitoStatement.Action
        : [cognitoStatement.Action]
    ).slice().sort();
    expect(actions).toEqual([
      "cognito-idp:CreateIdentityProvider",
      "cognito-idp:DeleteIdentityProvider",
      "cognito-idp:UpdateIdentityProvider",
    ]);
    expect(cognitoStatement.Resource).not.toBe("*");
    const poolLogicalId = Object.keys(template.findResources("AWS::Cognito::UserPool"))[0];
    expect(cognitoStatement.Resource).toEqual({ "Fn::GetAtt": [poolLogicalId, "Arn"] });
  });

  test("push outbox worker is scheduled and reads the Firebase secret from SSM", () => {
    const { template } = synthStack();
    const [pushLogicalId, fn] = pushHandlerEntry(template);
    expect(fn.Properties.FunctionName).toBe("mediaclub-push-outbox");
    expect(fn.Properties.Handler).toBe("com.flo.mediaclub.backend.PushOutboxHandler");
    expect(fn.Properties.Runtime).toBe("java21");
    expect(fn.Properties.Environment.Variables.TABLE_NAME).toBeDefined();
    expect(fn.Properties.Environment.Variables.MEDIACLUB_REGION).toBe("us-east-1");
    expect(fn.Properties.Environment.Variables.FIREBASE_SERVICE_ACCOUNT_PARAMETER).toBe(
      "/mediaclub/firebase/service-account",
    );
    expect(fn.Properties.Environment.Variables).not.toHaveProperty("DYNAMODB_ENDPOINT");
    const statements = attachedPolicyStatements(template, roleLogicalIdOf(fn.Properties));
    expect(
      statements.some(
        (statement: any) =>
          JSON.stringify(statement.Action).includes("ssm:GetParameter") &&
          JSON.stringify(statement).includes("/mediaclub/firebase/service-account"),
      ),
    ).toBe(true);
    for (const action of [
      "dynamodb:GetItem",
      "dynamodb:Query",
      "dynamodb:PutItem",
      "dynamodb:DeleteItem",
    ]) {
      expect(
        statements.some(
          (statement: any) => JSON.stringify(statement.Action).includes(action),
        ),
      ).toBe(true);
    }

    const rules = template.findResources("AWS::Events::Rule");
    const scheduled = Object.entries(rules).find(([, rule]: [string, any]) =>
      JSON.stringify(rule.Properties.ScheduleExpression).includes("rate(1 minute)"),
    ) as [string, any] | undefined;
    expect(scheduled).toBeDefined();
    expect(JSON.stringify(scheduled![1].Properties.Targets)).toContain(pushLogicalId);

    const permissions = template.findResources("AWS::Lambda::Permission");
    const invokePermission = Object.values(permissions).find(
      (permission: any) =>
        JSON.stringify(permission.Properties.FunctionName).includes(pushLogicalId) &&
        permission.Properties.Principal === "events.amazonaws.com",
    );
    expect(invokePermission).toBeDefined();
  });

  test("scheduled notification sweep runs on its own 15-minute schedule", () => {
    const { template } = synthStack();
    const [sweepLogicalId, fn] = sweepHandlerEntry(template);
    expect(fn.Properties.FunctionName).toBe("mediaclub-scheduled-notifications");
    expect(fn.Properties.Handler).toBe("com.flo.mediaclub.backend.ScheduledNotificationHandler");
    expect(fn.Properties.Runtime).toBe("java21");
    expect(fn.Properties.Environment.Variables.TABLE_NAME).toBeDefined();
    expect(fn.Properties.Environment.Variables.MEDIACLUB_REGION).toBe("us-east-1");
    expect(fn.Properties.Environment.Variables).not.toHaveProperty(
      "FIREBASE_SERVICE_ACCOUNT_PARAMETER",
    );

    const statements = attachedPolicyStatements(template, roleLogicalIdOf(fn.Properties));
    for (const action of ["dynamodb:GetItem", "dynamodb:Query", "dynamodb:PutItem"]) {
      expect(
        statements.some(
          (statement: any) => JSON.stringify(statement.Action).includes(action),
        ),
      ).toBe(true);
    }
    expect(
      statements.some((statement: any) =>
        JSON.stringify(statement.Action).includes("ssm:GetParameter"),
      ),
    ).toBe(false);

    const rules = template.findResources("AWS::Events::Rule");
    const scheduled = Object.entries(rules).find(([, rule]: [string, any]) =>
      JSON.stringify(rule.Properties.ScheduleExpression).includes("rate(15 minutes)"),
    ) as [string, any] | undefined;
    expect(scheduled).toBeDefined();
    expect(JSON.stringify(scheduled![1].Properties.Targets)).toContain(sweepLogicalId);

    const permissions = template.findResources("AWS::Lambda::Permission");
    const invokePermission = Object.values(permissions).find(
      (permission: any) =>
        JSON.stringify(permission.Properties.FunctionName).includes(sweepLogicalId) &&
        permission.Properties.Principal === "events.amazonaws.com",
    );
    expect(invokePermission).toBeDefined();
  });

  test("push outbox worker errors and permanent failures alert through SNS", () => {
    const { template } = synthStack();
    const [pushLogicalId] = pushHandlerEntry(template);
    const topics = template.findResources("AWS::SNS::Topic");
    const topicEntries = Object.entries(topics) as [string, any][];
    expect(topicEntries).toHaveLength(1);
    expect(topicEntries[0][1].Properties.TopicName).toBe("mediaclub-alerts");
    const topicLogicalId = topicEntries[0][0];
    expect(Object.keys(template.findResources("AWS::SNS::Subscription"))).toHaveLength(0);

    const alarms = template.findResources("AWS::CloudWatch::Alarm");
    const names = Object.values(alarms) as any[];
    const errorAlarm = names.find((entry: any) =>
      JSON.stringify(entry.Properties.Dimensions).includes(pushLogicalId),
    );
    expect(errorAlarm).toBeDefined();
    expect(errorAlarm!.Properties.Namespace).toBe("AWS/Lambda");
    expect(errorAlarm!.Properties.MetricName).toBe("Errors");
    expect(errorAlarm!.Properties.Threshold).toBe(1);
    expect(JSON.stringify(errorAlarm!.Properties.Dimensions)).toContain("FunctionName");
    expect(errorAlarm!.Properties.AlarmActions).toContainEqual({ Ref: topicLogicalId });

    const permanentAlarm = names.find(
      (entry: any) => entry.Properties.Namespace === "MediaClub/Push",
    );
    expect(permanentAlarm).toBeDefined();
    expect(permanentAlarm!.Properties.MetricName).toBe("PermanentFailures");
    expect(permanentAlarm!.Properties.Statistic).toBe("Sum");
    expect(JSON.stringify(permanentAlarm!.Properties.Dimensions)).toContain("PushOutbox");
    expect(permanentAlarm!.Properties.Threshold).toBe(1);
    expect(permanentAlarm!.Properties.AlarmActions).toContainEqual({ Ref: topicLogicalId });
  });

  test("configured alertEmail adds an SNS email subscription", () => {
    const { template } = synthStack({ alertEmail: "ops@example.com" });
    const topics = Object.keys(template.findResources("AWS::SNS::Topic"));
    expect(topics).toHaveLength(1);
    template.hasResourceProperties("AWS::SNS::Subscription", {
      Protocol: "email",
      Endpoint: "ops@example.com",
      TopicArn: { Ref: topics[0] },
    });
  });

  test("push outbox worker KMS decrypt targets default SSM key or explicit key ARN", () => {
    const defaultTemplate = synthStack().template;
    const [, defaultFn] = pushHandlerEntry(defaultTemplate);
    const defaultStatements = attachedPolicyStatements(
      defaultTemplate,
      roleLogicalIdOf(defaultFn.Properties),
    );
    const defaultKms = defaultStatements.find((statement: any) =>
      JSON.stringify(statement.Action).includes("kms:Decrypt"),
    );
    expect(defaultKms).toBeDefined();
    expect(defaultKms.Effect).toBe("Allow");
    expect(defaultKms.Resource).not.toBe("*");
    expect(JSON.stringify(defaultKms.Resource)).toContain(":key/*");
    expect(JSON.stringify(defaultKms.Resource)).not.toContain(":alias/");
    expect(JSON.stringify(defaultKms.Condition)).toContain("kms:ViaService");
    expect(JSON.stringify(defaultKms.Condition)).toContain("ssm.us-east-1.amazonaws.com");
    expect(JSON.stringify(defaultKms.Condition)).toContain("kms:ResourceAliases");
    expect(JSON.stringify(defaultKms.Condition)).toContain("alias/aws/ssm");

    const keyArn =
      "arn:aws:kms:us-east-1:123456789012:key/ffffffff-12ab-34cd-56ef-1234567890ab";
    const { template } = synthStack({ firebaseServiceAccountKmsKeyArn: keyArn });
    const [, fn] = pushHandlerEntry(template);
    const statements = attachedPolicyStatements(template, roleLogicalIdOf(fn.Properties));
    const kms = statements.find((statement: any) =>
      JSON.stringify(statement.Action).includes("kms:Decrypt"),
    );
    expect(kms).toBeDefined();
    expect(kms.Effect).toBe("Allow");
    expect(kms.Resource).toBe(keyArn);
    expect(JSON.stringify(kms.Condition)).toContain("kms:ViaService");
    expect(JSON.stringify(kms.Condition)).not.toContain("kms:ResourceAliases");
  });

  test("push outbox worker uses a configured Firebase SSM parameter name", () => {
    const paramName = "/mediaclub/test/firebase-service-account";
    const { template } = synthStack({ firebaseServiceAccountParamName: paramName });
    const [, fn] = pushHandlerEntry(template);
    expect(fn.Properties.Environment.Variables.FIREBASE_SERVICE_ACCOUNT_PARAMETER).toBe(paramName);
    const statements = attachedPolicyStatements(template, roleLogicalIdOf(fn.Properties));
    const ssm = statements.find(
      (statement: any) =>
        JSON.stringify(statement.Action).includes("ssm:GetParameter") &&
        JSON.stringify(statement).includes(paramName),
    );
    expect(ssm).toBeDefined();
    expect(JSON.stringify(ssm)).not.toContain("/mediaclub/firebase/service-account");

    const templateJson = JSON.stringify(template.toJSON());
    expect(templateJson).not.toContain("resolve:ssm-secure");
    expect(templateJson).not.toContain("{{resolve:");
  });

  test("Google-only deployment omits Apple IdP and scopes SSM access to the Google secret", () => {
    const { template } = synthStack({ apple: false });

    const providers = template.findResources("Custom::CognitoIdentityProvider");
    const resources = Object.values(providers) as any[];
    expect(resources).toHaveLength(1);
    expect(resources[0].Properties.ProviderType).toBe("Google");
    expect(resources[0].Properties.ProviderName).toBe("Google");
    expect(Object.keys(providers)).not.toContain("AppleIdp");

    const templateJson = JSON.stringify(template.toJSON());
    expect(templateJson).not.toContain("mediaclub/apple/private-key");

    const clients = template.findResources("AWS::Cognito::UserPoolClient");
    const client = Object.values(clients)[0].Properties;
    expect(client.SupportedIdentityProviders).toEqual(["COGNITO", "Google"]);

    const clientResource = Object.values(clients)[0] as any;
    const providerLogicalId = Object.keys(providers)[0];
    const dependsOn = Array.isArray(clientResource.DependsOn)
      ? clientResource.DependsOn
      : [clientResource.DependsOn];
    expect(dependsOn).toContain(providerLogicalId);

    const policies = template.findResources("AWS::IAM::Policy");
    const statements = Object.values(policies).flatMap(
      (policy: any) => policy.Properties.PolicyDocument.Statement,
    );
    const ssmStatement = statements.find(
      (statement: any) =>
        JSON.stringify(statement.Action).includes("ssm:GetParameter") &&
        JSON.stringify(statement).includes("mediaclub/google/client-secret"),
    );
    expect(ssmStatement).toBeDefined();
    expect(JSON.stringify(ssmStatement)).not.toContain("mediaclub/apple/private-key");
  });

  test("Apple IdP configuration must be all-or-nothing", () => {
    const app = new cdk.App();
    expect(
      () =>
        new MediaClubStack(app, "PartialAppleStack", {
          env: { account: "123456789012", region: "us-east-1" },
          googleClientId: "google-client-id.apps.googleusercontent.com",
          appleClientId: "com.flo.mediaclub.service",
          cognitoDomainPrefix: "mediaclub-test-domain",
        }),
    ).toThrow(/all-or-nothing/);
  });

  test("Android app client is public PKCE authorization-code with openid email profile", () => {
    const { template } = synthStack();
    const clients = template.findResources("AWS::Cognito::UserPoolClient");
    const client = Object.values(clients)[0].Properties;
    expect(client.ClientName).toBe("mediaclub-android");
    expect(client.GenerateSecret).toBeFalsy();
    expect(client.AllowedOAuthFlowsUserPoolClient).toBe(true);
    expect(client.AllowedOAuthFlows).toEqual(["code"]);
    expect(client.AllowedOAuthScopes).toEqual([
      "openid",
      "email",
      "profile",
      "aws.cognito.signin.user.admin",
    ]);
    expect(client.CallbackURLs).toEqual(["com.flo.mediaclub://callback"]);
    expect(client.LogoutURLs).toEqual(["com.flo.mediaclub://callback"]);
    expect(client.DefaultRedirectURI).toBe("com.flo.mediaclub://callback");
    expect(client.SupportedIdentityProviders).toEqual(
      expect.arrayContaining(["COGNITO", "Google", "SignInWithApple"]),
    );
    expect(client.SupportedIdentityProviders).toHaveLength(3);

    const clientResource = Object.values(clients)[0] as any;
    const providerLogicalIds = Object.keys(
      template.findResources("Custom::CognitoIdentityProvider"),
    );
    const dependsOn = Array.isArray(clientResource.DependsOn)
      ? clientResource.DependsOn
      : [clientResource.DependsOn];
    expect(dependsOn).toEqual(expect.arrayContaining(providerLogicalIds));
  });

  test("Managed Login branding is assigned to the Android app client", () => {
    const { template } = synthStack();
    template.hasResourceProperties("AWS::Cognito::ManagedLoginBranding", {
      UseCognitoProvidedValues: true,
      UserPoolId: Match.anyValue(),
      ClientId: Match.anyValue(),
    });
    const branding = Object.values(
      template.findResources("AWS::Cognito::ManagedLoginBranding"),
    )[0] as any;
    const clientLogicalId = Object.keys(
      template.findResources("AWS::Cognito::UserPoolClient"),
    )[0];
    const poolLogicalId = Object.keys(template.findResources("AWS::Cognito::UserPool"))[0];
    expect(JSON.stringify(branding.Properties.ClientId)).toContain(clientLogicalId);
    expect(JSON.stringify(branding.Properties.UserPoolId)).toContain(poolLogicalId);
  });

  test("Lambda asset is staged unpacked, not a zip-of-zip", () => {
    const assetPath = path.join(__dirname, "..", "..", "backend", "build", "lambda");
    expect(fs.existsSync(path.join(assetPath, "com", "flo", "mediaclub", "backend", "ApiGatewayHandler.class"))).toBe(
      true,
    );
    expect(fs.existsSync(path.join(assetPath, "com", "flo", "mediaclub", "backend", "PushOutboxHandler.class"))).toBe(
      true,
    );
    expect(
      fs.existsSync(path.join(assetPath, "com", "flo", "mediaclub", "backend", "ScheduledNotificationHandler.class")),
    ).toBe(true);
    expect(fs.readdirSync(assetPath).filter((entry) => entry.toLowerCase().endsWith(".zip"))).toEqual([]);
    const libDir = path.join(assetPath, "lib");
    expect(fs.readdirSync(libDir).some((entry) => entry.endsWith(".jar"))).toBe(true);
  });

  test("stack outputs expose API and Cognito configuration for the app", () => {
    const { template } = synthStack();
    for (const key of [
      "ApiBaseUrl",
      "UserPoolId",
      "UserPoolClientId",
      "CognitoDomain",
      "CognitoDomainPrefix",
      "LambdaFunctionName",
      "TableName",
      "Region",
    ]) {
      template.hasOutput(key, {});
    }
  });
});
