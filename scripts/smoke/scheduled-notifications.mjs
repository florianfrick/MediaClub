import path from "node:path";

/**
 * Verifies the split scheduled workers on the deployed stack:
 * - creating a club writes its `CLUB_INDEX` registry row;
 * - the 15-minute sweep Lambda turns a meeting inside the 24-hour window into a
 *   deduplicated reminder notification plus a push outbox row;
 * - the minute outbox Lambda still runs standalone and drops outbox rows for
 *   members without device tokens;
 * - deleting the club removes the registry row in the same transaction.
 */
function invokeWorker(h, functionName, label) {
  const responseFile = path.join(h.tempDir, `${functionName}-response.json`);
  const stdout = h.runAws([
    "lambda",
    "invoke",
    "--function-name",
    functionName,
    "--region",
    h.region,
    "--cli-binary-format",
    "raw-in-base64-out",
    "--payload",
    "{}",
    responseFile,
    "--output",
    "json",
  ]);
  let metadata = {};
  try {
    metadata = JSON.parse(stdout || "{}");
  } catch {
    // The AWS CLI may omit JSON metadata; a missing FunctionError means success.
  }
  h.check(!metadata.FunctionError, `${label} runs without error`);
}

export default {
  name: "scheduled notification sweep",
  async run(h) {
    const club = await h.createClub({ as: "alex", name: `smoke-${h.runId} sweep` });
    const alexSub = h.user("alex");
    const mayaSub = h.user("maya");

    const invite = await h.createInvite(club.id, { as: "alex" });
    h.expectStatus(
      await h.request("POST", "/clubs/join", {
        as: "maya",
        body: { code: invite.code, memberName: "Smoke maya" },
      }),
      201,
      "maya joins the smoke club",
    );
    h.check(
      Boolean(h.ddbGet("CLUB_INDEX", `CLUB#${club.id}`)),
      "club creation writes the CLUB_INDEX registry row",
    );

    const meetingStartsAt = new Date(
      Math.floor(Date.now() / 1000) * 1000 + 23 * 60 * 60 * 1000,
    ).toISOString();
    const meetingResponse = await h.request("POST", `/clubs/${club.id}/meetings`, {
      as: "alex",
      body: { startsAt: meetingStartsAt, bookId: null, hasTime: true },
    });
    h.expectStatus(meetingResponse, 201, "schedule a meeting inside the 24-hour reminder window");
    const meeting = meetingResponse.body.meetings.find(
      (item) => Date.parse(item.startsAt) === Date.parse(meetingStartsAt),
    );
    h.check(Boolean(meeting?.id), "scheduled meeting appears in the response");

    invokeWorker(h, "mediaclub-scheduled-notifications", "scheduled notification sweep");

    let inbox = await h.request("GET", "/notifications", { as: "alex" });
    h.expectStatus(inbox, 200, "load reminder inbox");
    const reminders = inbox.body.notifications.filter(
      (item) => item.kind === "MEETING_REMINDER" && item.meetingId === meeting.id,
    );
    h.equal(reminders.length, 1, "sweep writes one MEETING_REMINDER for the meeting");
    h.equal(reminders[0].actorId, "system", "scheduled reminder uses the system actor");

    const outboxFor = (sub) =>
      h
        .ddbQueryAll("OUTBOX")
        .filter((item) => item.userId?.S === sub && item.kind?.S === "MEETING_REMINDER");
    h.check(outboxFor(alexSub).length === 1, "sweep writes one push outbox row for alex");
    h.check(outboxFor(mayaSub).length === 1, "sweep writes one push outbox row for maya");
    h.equal(
      outboxFor(alexSub)[0].notificationId?.S,
      reminders[0].id,
      "outbox row points at the reminder notification",
    );

    invokeWorker(h, "mediaclub-scheduled-notifications", "repeated scheduled notification sweep");
    inbox = await h.request("GET", "/notifications", { as: "alex" });
    h.expectStatus(inbox, 200, "reload reminder inbox");
    h.equal(
      inbox.body.notifications.filter(
        (item) => item.kind === "MEETING_REMINDER" && item.meetingId === meeting.id,
      ).length,
      1,
      "a second sweep does not duplicate the reminder",
    );
    h.check(outboxFor(alexSub).length === 1, "a second sweep does not duplicate the outbox row");

    invokeWorker(h, "mediaclub-push-outbox", "minute push outbox worker");
    h.equal(outboxFor(alexSub).length, 0, "outbox worker drops rows for members without tokens");
    h.equal(outboxFor(mayaSub).length, 0, "outbox worker drops rows for maya without tokens");

    const deleteResponse = await h.request("POST", `/clubs/${club.id}/proposals`, {
      as: "alex",
      body: { kind: "DELETE_CLUB" },
    });
    h.expectStatus(deleteResponse, 201, "owner directly deletes the smoke club");
    h.check(
      !h.ddbGet("CLUB_INDEX", `CLUB#${club.id}`),
      "club deletion removes the CLUB_INDEX registry row",
    );
  },
};
