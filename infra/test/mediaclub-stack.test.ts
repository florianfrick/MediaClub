import * as fs from "fs";
import * as path from "path";
import * as cdk from "aws-cdk-lib";
import { Match, Template } from "aws-cdk-lib/assertions";
import { MediaClubStack } from "../lib/mediaclub-stack";

function synthStack(options: { apple?: boolean } = {}): { stack: MediaClubStack; template: Template } {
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
    googleClientId: "google-client-id.apps.googleusercontent.com",
    ...appleProps,
    cognitoDomainPrefix: "mediaclub-test-domain",
    callbackUrl: "com.flo.mediaclub://callback",
    tableName: "MediaClub",
  });
  return { stack, template: Template.fromStack(stack) };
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
        }),
      },
    });
    const functions = template.findResources("AWS::Lambda::Function");
    const fn = Object.values(functions)[0].Properties;
    expect(fn.Environment.Variables).not.toHaveProperty("DYNAMODB_ENDPOINT");
    expect(fn.Code).toBeDefined();
  });

  test("Lambda role can read the Hardcover token SSM parameter", () => {
    const { template } = synthStack();
    const policies = template.findResources("AWS::IAM::Policy");
    const statements = Object.values(policies).flatMap(
      (policy: any) => policy.Properties.PolicyDocument.Statement,
    );
    const hardcover = statements.find((statement: any) =>
      JSON.stringify(statement).includes("mediaclub/hardcover-api-token"),
    );
    expect(hardcover).toBeDefined();
    expect(hardcover.Effect).toBe("Allow");
    expect(JSON.stringify(hardcover.Action)).toContain("ssm:GetParameter");
  });

  test("HTTP API has twelve JWT-authorized routes and a 2.0 Lambda integration", () => {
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
        "POST /clubs/join",
        "GET /clubs/{clubId}/library",
        "POST /clubs/{clubId}/books",
        "PUT /clubs/{clubId}/books/{bookId}/progress",
        "POST /clubs/{clubId}/books/{bookId}/complete",
        "PUT /clubs/{clubId}/books/{bookId}/rating",
        "PUT /clubs/{clubId}/books/{bookId}/hidden",
        "PUT /clubs/{clubId}/books/{bookId}/skipped",
        "POST /clubs/{clubId}/invites",
        "POST /clubs/{clubId}/leave",
      ].sort(),
    );
    for (const props of routeProps) {
      expect(props.AuthorizationType).toBe("JWT");
      expect(props.AuthorizerId).toBeDefined();
      expect(JSON.stringify(props.Target)).toContain("integrations/");
    }
    template.resourceCountIs("AWS::ApiGatewayV2::Route", 12);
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

  test("IdP custom resources share one inline Node Lambda with a scoped IAM role", () => {
    const { template } = synthStack();
    const functions = template.findResources("AWS::Lambda::Function");
    expect(Object.keys(functions)).toHaveLength(2);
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
