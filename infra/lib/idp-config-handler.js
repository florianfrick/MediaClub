"use strict";

/**
 * CloudFormation custom resource handler that configures the Cognito Google and
 * Apple identity providers at deploy time.
 *
 * CloudFormation cannot resolve SSM SecureString dynamic references inside
 * AWS::Cognito::UserPoolIdentityProvider ProviderDetails, so the stack passes
 * only SSM parameter names here. This handler reads the secrets with
 * decryption and calls the Cognito identity provider APIs. Secrets are never
 * returned in the custom resource response or written to logs.
 *
 * Runtime-provided modules only: @aws-sdk/client-ssm and
 * @aws-sdk/client-cognito-identity-provider ship with the Node.js Lambda
 * runtime, so no bundling or new dependencies are required.
 */

const { SSMClient, GetParameterCommand } = require("@aws-sdk/client-ssm");
const {
  CognitoIdentityProviderClient,
  CreateIdentityProviderCommand,
  UpdateIdentityProviderCommand,
  DeleteIdentityProviderCommand,
} = require("@aws-sdk/client-cognito-identity-provider");

const ssm = new SSMClient({});
const cognito = new CognitoIdentityProviderClient({});

async function readSecret(parameterName, parameterVersion) {
  const name = parameterVersion ? `${parameterName}:${parameterVersion}` : parameterName;
  const result = await ssm.send(new GetParameterCommand({ Name: name, WithDecryption: true }));
  if (!result.Parameter || !result.Parameter.Value) {
    throw new Error(`SSM parameter ${parameterName} has no value`);
  }
  return result.Parameter.Value;
}

async function buildProviderDetails(props) {
  const secret = await readSecret(props.SecretParameterName, props.SecretParameterVersion);
  if (props.ProviderType === "Google") {
    return {
      client_id: props.ClientId,
      client_secret: secret,
      authorize_scopes: props.Scopes,
    };
  }
  if (props.ProviderType === "SignInWithApple") {
    return {
      client_id: props.ClientId,
      team_id: props.TeamId,
      key_id: props.KeyId,
      private_key: secret,
      authorize_scopes: props.Scopes,
    };
  }
  throw new Error(`Unsupported ProviderType: ${props.ProviderType}`);
}

function isDuplicateProvider(err) {
  return (
    !!err &&
    (err.name === "DuplicateProviderException" ||
      err.name === "ResourceExistsException" ||
      /already exists/i.test(err.message || ""))
  );
}

function isNotFound(err) {
  return (
    !!err &&
    (err.name === "ResourceNotFoundException" || /not found/i.test(err.message || ""))
  );
}

async function createProvider(props, details) {
  await cognito.send(
    new CreateIdentityProviderCommand({
      UserPoolId: props.UserPoolId,
      ProviderName: props.ProviderName,
      ProviderType: props.ProviderType,
      ProviderDetails: details,
      AttributeMapping: props.AttributeMapping,
    }),
  );
}

async function updateProvider(props, details) {
  await cognito.send(
    new UpdateIdentityProviderCommand({
      UserPoolId: props.UserPoolId,
      ProviderName: props.ProviderName,
      ProviderDetails: details,
      AttributeMapping: props.AttributeMapping,
    }),
  );
}

async function deleteProvider(userPoolId, providerName) {
  try {
    await cognito.send(
      new DeleteIdentityProviderCommand({ UserPoolId: userPoolId, ProviderName: providerName }),
    );
  } catch (err) {
    if (!isNotFound(err)) throw err;
  }
}

async function upsertProvider(props) {
  const details = await buildProviderDetails(props);
  try {
    await createProvider(props, details);
  } catch (err) {
    if (!isDuplicateProvider(err)) throw err;
    try {
      await updateProvider(props, details);
    } catch (updateErr) {
      if (!isNotFound(updateErr)) throw updateErr;
      await createProvider(props, details);
    }
  }
}

function physicalIdFor(props) {
  return `${props.UserPoolId}|${props.ProviderName}`;
}

async function respond(event, status, reason, physicalResourceId) {
  const body = JSON.stringify({
    Status: status,
    Reason: reason,
    PhysicalResourceId: physicalResourceId,
    StackId: event.StackId,
    RequestId: event.RequestId,
    LogicalResourceId: event.LogicalResourceId,
  });
  // The ResponseURL is a pre-signed S3 URL; send no extra headers so the
  // signature stays valid.
  await fetch(event.ResponseURL, { method: "PUT", body });
}

exports.handler = async (event) => {
  const props = event.ResourceProperties || {};
  const oldProps = event.OldResourceProperties || {};
  const physicalId = event.PhysicalResourceId || physicalIdFor(props);

  console.log(
    JSON.stringify({
      requestType: event.RequestType,
      logicalResourceId: event.LogicalResourceId,
      provider: props.ProviderName,
      userPoolId: props.UserPoolId,
    }),
  );

  try {
    if (event.RequestType === "Delete") {
      await deleteProvider(props.UserPoolId, props.ProviderName);
      await respond(event, "SUCCESS", "Deleted", physicalId);
      return;
    }

    const replaced =
      event.RequestType === "Update" &&
      (oldProps.UserPoolId !== props.UserPoolId ||
        oldProps.ProviderName !== props.ProviderName ||
        oldProps.ProviderType !== props.ProviderType);

    if (replaced) {
      await deleteProvider(oldProps.UserPoolId, oldProps.ProviderName);
    }

    await upsertProvider(props);
    await respond(event, "SUCCESS", "Configured", physicalIdFor(props));
  } catch (err) {
    console.error(
      JSON.stringify({
        message: "Identity provider configuration failed",
        provider: props.ProviderName,
        userPoolId: props.UserPoolId,
        error: err && err.name,
        detail: err && err.message,
      }),
    );
    await respond(event, "FAILED", (err && err.message) || "Unknown error", physicalId);
  }
};
