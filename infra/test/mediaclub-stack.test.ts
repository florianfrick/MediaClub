import * as fs from "fs";
import * as path from "path";
import * as cdk from "aws-cdk-lib";
import { Match, Template } from "aws-cdk-lib/assertions";
import { MediaClubStack } from "../lib/mediaclub-stack";

function synthStack(): { stack: MediaClubStack; template: Template } {
  const app = new cdk.App();
  const stack = new MediaClubStack(app, "TestMediaClubStack", {
    env: { account: "123456789012", region: "us-east-1" },
    googleClientId: "google-client-id.apps.googleusercontent.com",
    appleClientId: "com.flo.mediaclub.service",
    appleTeamId: "TEAM123456",
    appleKeyId: "KEY1234567",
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

  test("HTTP API has four JWT-authorized routes and a 2.0 Lambda integration", () => {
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
        "GET /clubs/{clubId}/library",
        "POST /clubs/{clubId}/books",
        "PUT /clubs/{clubId}/books/{bookId}/progress",
        "POST /clubs/{clubId}/books/{bookId}/complete",
      ].sort(),
    );
    for (const props of routeProps) {
      expect(props.AuthorizationType).toBe("JWT");
      expect(props.AuthorizerId).toBeDefined();
      expect(JSON.stringify(props.Target)).toContain("integrations/");
    }
    template.resourceCountIs("AWS::ApiGatewayV2::Route", 4);
  });

  test("Cognito user pool is Essentials with Google/Apple OIDC providers and managed login", () => {
    const { template } = synthStack();
    template.hasResourceProperties("AWS::Cognito::UserPool", {
      UserPoolName: "mediaclub-users",
      UserPoolTier: "ESSENTIALS",
    });

    template.hasResourceProperties("AWS::Cognito::UserPoolDomain", {
      Domain: "mediaclub-test-domain",
      ManagedLoginVersion: 2,
    });

    const providers = template.findResources("AWS::Cognito::UserPoolIdentityProvider");
    const providerProps = Object.values(providers).map((p: any) => p.Properties);
    const google = providerProps.find((p: any) => p.ProviderType === "Google");
    const apple = providerProps.find((p: any) => p.ProviderType === "SignInWithApple");
    expect(google).toBeDefined();
    expect(apple).toBeDefined();
    expect(google.ProviderDetails.client_id).toBe("google-client-id.apps.googleusercontent.com");
    expect(JSON.stringify(google.ProviderDetails.client_secret)).toContain(
      "resolve:ssm-secure:/mediaclub/google/client-secret",
    );
    expect(apple.ProviderDetails.client_id).toBe("com.flo.mediaclub.service");
    expect(apple.ProviderDetails.team_id).toBe("TEAM123456");
    expect(apple.ProviderDetails.key_id).toBe("KEY1234567");
    expect(JSON.stringify(apple.ProviderDetails.private_key)).toContain(
      "resolve:ssm-secure:/mediaclub/apple/private-key",
    );
  });

  test("Android app client is public PKCE authorization-code with openid email profile", () => {
    const { template } = synthStack();
    const clients = template.findResources("AWS::Cognito::UserPoolClient");
    const client = Object.values(clients)[0].Properties;
    expect(client.ClientName).toBe("mediaclub-android");
    expect(client.GenerateSecret).toBeFalsy();
    expect(client.AllowedOAuthFlowsUserPoolClient).toBe(true);
    expect(client.AllowedOAuthFlows).toEqual(["code"]);
    expect(client.AllowedOAuthScopes).toEqual(["openid", "email", "profile"]);
    expect(client.CallbackURLs).toEqual(["com.flo.mediaclub://callback"]);
    expect(client.LogoutURLs).toEqual(["com.flo.mediaclub://callback"]);
    expect(client.DefaultRedirectURI).toBe("com.flo.mediaclub://callback");
    expect(client.SupportedIdentityProviders).toEqual(
      expect.arrayContaining(["Google", "SignInWithApple"]),
    );
    expect(client.SupportedIdentityProviders).toHaveLength(2);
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
