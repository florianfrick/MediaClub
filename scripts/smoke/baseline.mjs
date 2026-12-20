/**
 * Baseline smoke journey across the core club lifecycle:
 * club creation, invite/join/leave/rejoin, public preview, questions,
 * meetings, notification preferences and device tokens, personal library,
 * recurring series, and unanimous governance including delete-club cleanup.
 *
 * It intentionally avoids external metadata providers (Hardcover/TMDB) so a
 * baseline run fails only when MediaClub itself is broken. For a unique new
 * feature, write a scenario module using the same harness helpers instead.
 */
export default {
  name: "baseline club lifecycle",
  async run(h) {
    const alex = "alex";
    const maya = "maya";
    const alexSub = h.user(alex);
    const mayaSub = h.user(maya);
    const clubName = `smoke-${h.runId} club`;

    const club = await h.createClub({ as: alex, name: clubName, privacy: "PRIVATE" });
    h.check(Boolean(club.id?.startsWith("club-")), "created club has a generated id");
    h.equal(club.name, clubName, "created club keeps the smoke name");
    h.equal(club.privacy, "PRIVATE", "club starts private");

    let response = await h.request("GET", "/clubs", { as: alex });
    h.expectStatus(response, 200, "list clubs");
    h.check(
      response.body.clubs.some((entry) => entry.id === club.id && entry.name === clubName),
      "created club appears in the creator's club list",
    );

    const invite = await h.createInvite(club.id, { as: alex });
    h.check(typeof invite.code === "string" && invite.code.length > 0, "invite has a code");
    h.check(invite.link.includes(invite.code), "invite link contains the code");

    response = await h.request("POST", "/clubs/join", {
      as: maya,
      body: { code: invite.code, memberName: "Smoke maya" },
    });
    h.expectStatus(response, 201, "second member joins");
    h.equal(response.body.id, club.id, "join returns the smoke club");

    response = await h.request("GET", "/clubs", { as: maya });
    h.expectStatus(response, 200, "list second member's clubs");
    h.check(
      response.body.clubs.some((entry) => entry.id === club.id),
      "joined club appears in the second member's club list",
    );

    response = await h.request("POST", `/clubs/${club.id}/leave`, { as: maya });
    h.expectStatus(response, 200, "second member leaves");
    h.equal(response.body.status, "LEFT", "leave reports LEFT status");

    response = await h.request("POST", "/clubs/join", {
      as: maya,
      body: { code: invite.code, memberName: "Smoke maya" },
    });
    h.expectStatus(response, 200, "second member rejoins with the same invite");
    h.equal(response.body.id, club.id, "rejoin returns the smoke club");

    response = await h.request("PUT", `/clubs/${club.id}/privacy`, {
      as: maya,
      body: { privacy: "PUBLIC" },
    });
    h.expectStatus(response, 200, "make club public");
    h.equal(response.body.privacy, "PUBLIC", "privacy update returns PUBLIC");

    response = await h.request("GET", `/public/invites/${encodeURIComponent(invite.code)}`, {
      anonymous: true,
    });
    h.expectStatus(response, 200, "anonymous public invite preview");
    h.equal(response.body.club.id, club.id, "public preview returns the smoke club");
    h.check(
      response.body.members.some((member) => member.id === alexSub) &&
        response.body.members.some((member) => member.id === mayaSub),
      "public preview lists both smoke members",
    );
    h.check(
      Array.isArray(response.body.books) &&
        Array.isArray(response.body.meetings) &&
        Array.isArray(response.body.series) &&
        Array.isArray(response.body.proposals) &&
        Array.isArray(response.body.questions),
      "public preview includes all club sections",
    );

    response = await h.request("PUT", `/clubs/${club.id}/privacy`, {
      as: alex,
      body: { privacy: "PRIVATE" },
    });
    h.expectStatus(response, 200, "make club private again");
    h.equal(response.body.privacy, "PRIVATE", "privacy update returns PRIVATE");

    response = await h.request("GET", `/public/invites/${encodeURIComponent(invite.code)}`, {
      anonymous: true,
    });
    h.expectStatus(response, 403, "anonymous public preview is refused for a private club");

    response = await h.request("POST", `/clubs/${club.id}/questions`, {
      as: alex,
      body: { prompt: "What did you think?", scope: "CLUB" },
    });
    h.expectStatus(response, 201, "create club question");
    const question = response.body.questions.find((item) => item.prompt === "What did you think?");
    h.check(Boolean(question?.id), "created question appears in the library snapshot");
    h.equal(question.scope, "CLUB", "created question has CLUB scope");

    response = await h.request("PUT", `/clubs/${club.id}/questions/${question.id}`, {
      as: maya,
      body: { prompt: "Updated question" },
    });
    h.expectStatus(response, 200, "edit club question");
    h.check(
      response.body.questions.some((item) => item.id === question.id && item.prompt === "Updated question"),
      "edited question prompt is returned",
    );

    const meetingStartsAt = new Date(
      Math.floor(Date.now() / 1000) * 1000 + 7 * 24 * 60 * 60 * 1000,
    ).toISOString();
    response = await h.request("POST", `/clubs/${club.id}/meetings`, {
      as: alex,
      body: { startsAt: meetingStartsAt, bookId: null, hasTime: true },
    });
    h.expectStatus(response, 201, "schedule one-off meeting");
    const meeting = response.body.meetings.find(
      (item) => Date.parse(item.startsAt) === Date.parse(meetingStartsAt),
    );
    h.check(Boolean(meeting?.id), "scheduled meeting appears in the response");
    h.equal(meeting.status, "ACTIVE", "scheduled meeting is ACTIVE");

    response = await h.request("PUT", `/clubs/${club.id}/meetings/${meeting.id}/rsvp`, {
      as: maya,
      body: { response: "NO" },
    });
    h.expectStatus(response, 200, "RSVP no to meeting");
    h.equal(
      response.body.meetings.find((item) => item.id === meeting.id)?.rsvps?.[mayaSub],
      "NO",
      "RSVP is stored for the second member",
    );

    response = await h.request("POST", `/clubs/${club.id}/meetings/${meeting.id}/cancel`, {
      as: alex,
    });
    h.expectStatus(response, 200, "cancel meeting");
    h.equal(
      response.body.meetings.find((item) => item.id === meeting.id)?.status,
      "CANCELED",
      "canceled meeting reports CANCELED status",
    );

    const startDate = new Date().toISOString().slice(0, 10);
    response = await h.request("POST", `/clubs/${club.id}/series`, {
      as: alex,
      body: {
        startDate,
        frequency: "WEEKLY",
        localTime: "19:30",
        timeZone: "UTC",
        rotation: [alexSub, mayaSub],
        hasTime: true,
      },
    });
    h.expectStatus(response, 201, "create recurring meeting series");
    const series = response.body.series[0];
    h.check(Boolean(series?.id), "created series appears in the response");
    h.equal(series.rotation, [alexSub, mayaSub], "series rotation preserves order");

    response = await h.request("PUT", `/clubs/${club.id}/series/${series.id}`, {
      as: maya,
      body: { rotation: [mayaSub, alexSub] },
    });
    h.expectStatus(response, 200, "edit series rotation");
    h.equal(
      response.body.series.find((item) => item.id === series.id)?.rotation,
      [mayaSub, alexSub],
      "series rotation update is returned",
    );

    response = await h.request("DELETE", `/clubs/${club.id}/series/${series.id}`, {
      as: alex,
    });
    h.expectStatus(response, 200, "delete recurring series");
    h.check(
      !response.body.series.some((item) => item.id === series.id),
      "deleted series is no longer listed",
    );

    response = await h.request("GET", "/notifications", { as: maya });
    h.expectStatus(response, 200, "load notification inbox");
    h.check(
      Array.isArray(response.body.notifications) && response.body.notifications.length > 0,
      "second member receives notifications from club activity",
    );
    h.check(response.body.unreadCount > 0, "activity leaves unread notifications");

    response = await h.request("POST", "/notifications/read-all", { as: maya });
    h.expectStatus(response, 200, "mark all notifications read");
    h.equal(response.body.unreadCount, 0, "unread count clears after read-all");

    response = await h.request("GET", "/notifications/preferences", { as: maya });
    h.expectStatus(response, 200, "load default notification preferences");
    h.check(
      Array.isArray(response.body.enabledKinds) &&
        response.body.enabledKinds.includes("COMPLETED"),
      "default notification preferences include completion",
    );

    response = await h.request("PUT", "/notifications/preferences", {
      as: maya,
      body: { enabledKinds: ["COMPLETED", "MEMBER_JOINED"] },
    });
    h.expectStatus(response, 200, "save notification preferences");
    h.equal(
      [...response.body.enabledKinds].sort(),
      ["COMPLETED", "MEMBER_JOINED"],
      "saved notification preferences are returned",
    );

    response = await h.registerDeviceToken({ as: maya });
    h.expectStatus(response, 200, "register device token");
    h.equal(response.body.registered, true, "device token registration is acknowledged");
    const deviceToken = `smoke-${h.runId}-device`;
    response = await h.request("POST", "/notifications/device-tokens/remove", {
      as: maya,
      body: { token: deviceToken },
    });
    h.expectStatus(response, 200, "remove device token");
    h.equal(response.body.registered, false, "device token removal is acknowledged");

    response = await h.request("GET", "/me/library", { as: maya });
    h.expectStatus(response, 200, "load personal library");
    h.equal(response.body.currentMemberId, mayaSub, "personal library is scoped to the caller");
    h.check(Array.isArray(response.body.items), "personal library returns an item list");

    response = await h.request("POST", `/clubs/${club.id}/proposals`, {
      as: alex,
      body: { kind: "DELETE_CLUB" },
    });
    h.expectStatus(response, 201, "open delete-club proposal");
    const cancelable = response.body.proposals.find(
      (item) => item.kind === "DELETE_CLUB" && item.outcome === "PENDING",
    );
    h.check(Boolean(cancelable?.id), "delete-club proposal is pending");

    response = await h.request("PUT", `/clubs/${club.id}/proposals/${cancelable.id}/vote`, {
      as: alex,
      body: { vote: "YES" },
    });
    h.expectStatus(response, 200, "first member votes yes on delete-club");
    h.equal(
      response.body.proposals.find((item) => item.id === cancelable.id)?.outcome,
      "PENDING",
      "one yes vote leaves the proposal pending",
    );

    response = await h.request("POST", `/clubs/${club.id}/proposals/${cancelable.id}/cancel`, {
      as: maya,
    });
    h.expectStatus(response, 200, "blocking member cancels delete-club proposal");
    const canceled = response.body.proposals.find((item) => item.id === cancelable.id);
    h.equal(canceled?.outcome, "REJECTED", "canceled proposal is rejected");
    h.equal(canceled?.cancelledBy, mayaSub, "canceled proposal records who canceled it");

    response = await h.request("POST", `/clubs/${club.id}/proposals`, {
      as: alex,
      body: { kind: "DELETE_CLUB" },
    });
    h.expectStatus(response, 201, "open a second delete-club proposal");
    const deletable = response.body.proposals.find(
      (item) => item.kind === "DELETE_CLUB" && item.outcome === "PENDING",
    );
    h.check(Boolean(deletable?.id), "second delete-club proposal is pending");

    response = await h.request("PUT", `/clubs/${club.id}/proposals/${deletable.id}/vote`, {
      as: alex,
      body: { vote: "YES" },
    });
    h.expectStatus(response, 200, "first member votes yes on second delete-club");
    response = await h.request("PUT", `/clubs/${club.id}/proposals/${deletable.id}/vote`, {
      as: maya,
      body: { vote: "YES" },
    });
    h.expectStatus(response, 200, "second member votes yes on second delete-club");
    h.equal(
      response.body.proposals.find((item) => item.id === deletable.id)?.outcome,
      "APPROVED",
      "unanimous yes approves deleting the club",
    );

    response = await h.request("GET", "/clubs", { as: alex });
    h.expectStatus(response, 200, "list clubs after delete");
    h.check(
      !response.body.clubs.some((entry) => entry.id === club.id),
      "deleted club is gone from the creator's club list",
    );

    response = await h.request("GET", `/public/invites/${encodeURIComponent(invite.code)}`, {
      anonymous: true,
    });
    h.expectStatus(response, 404, "deleted club invite is no longer previewable");
  },
};
