# 0037 — Public clubs and pre-auth invite preview

Date: 2026-12-19
Status: accepted (owner request)

## Context

`docs/DESIGN.md` requires public clubs to be read-only views that anyone can
see, with joining still requiring an invite. The existing app gates every API
route behind authentication and only handles an invite deep link after sign-in.
The owner's user story is: a new user follows an invite link to a public club,
installs the app for the first time, and views the club before creating an
account or signing in.

## Decisions

- **Privacy editing.** `POST /clubs` accepts an optional `privacy`
  (`PRIVATE` default, `PUBLIC`); invalid values are `400`. Any active member
  can change an existing club's privacy with
  `PUT /clubs/{clubId}/privacy` taking `{"privacy":"PRIVATE"|"PUBLIC"}` and
  returning the updated `ClubDto`. No vote is required (changing privacy is
  not a destructive action).
- **Public invite preview route.** Add unauthenticated
  `GET /public/invites/{code}`. It normalizes the invite code like
  `POST /clubs/join`, requires the invite to exist and be unexpired, and
  returns the public club snapshot only when the invite's club has privacy
  `PUBLIC`. Malformed code: `400`; unknown code: `404`; expired code: `410`;
  private club: `403` without club data. This adds no new AWS resources and no
  public club directory.
- **Public snapshot contents.** Everything club-readable is readable by the
  public viewer: `PublicClubResponse` contains `club`, `members`, `books`,
  `questions`, `meetings`, `series`, and `proposals`, using the same DTOs as
  the member routes. There is no `currentMemberId`; participation is filtered
  with club read access, so revoked member data is excluded, `hidden` is
  always `null`, and raw progress, completion dates, ratings, likes, skipped
  flags, answers, non-archived questions, meetings/RSVPs, series, and
  proposals/votes are visible. Public reads never create or mutate data.
- **Public UI.** The signed-out public club screen displays the club name,
  privacy/read-only notice, a "Sign in to join" action, the library grouped by
  media type with member selection for raw participation values, meetings,
  and proposals. It exposes no write controls.
- **Pre-auth invite flow.** The existing deep link
  `com.flo.mediaclub://join?code=<code>` remains the invite link. In a
  Cognito build while signed out, the app calls
  `GET /public/invites/{code}`:
  - On `200`, it shows a read-only public club view before authentication,
    with a "Sign in to join" action.
  - On failure (private, expired, unknown, or unreachable), it falls back to
    the existing sign-in screen without exposing club data.
  - The pending invite code is preserved. After sign-in succeeds, the existing
    auto-join flow redeems it, so the public preview is not a substitute for
    joining. A user already signed in keeps the existing immediate-join flow.
- **App privacy UI.** Club creation lets the creator choose Private or Public
  (Private default). Club settings shows the current privacy and lets an
  active member switch it, with text explaining that public clubs are
  read-only and joining still requires an invite.
- **Docs and tests.** Update `docs/API.md`, `ClubApi`, the CDK route list and
  infra tests, app repositories/UI, and add domain/backend/app tests covering
  privacy changes, public snapshot filtering, auth gating, and pre-auth invite
  handling.

## Rules out

- Public club discovery, directories, or public-by-default clubs.
- Public joining or any unauthenticated write route.
- Exposing revoked member data, private hidden flags, or private clubs through
  the public route.
- Replacing invites with public join links.
- Notifications or other roadmap items in this slice.
