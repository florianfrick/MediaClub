# Media Club (books)

- Florian Frick
- Last updated: 2026-10-12

### Overview / Goal
- Minimal app to learn Kotlin and for personal use. Users create or join a book club to schedule meetings, track progress, and rate media.

### Functional Requirements
- Account creation (via google ideally), login, signout
- Club creation, deletion, join, leave, generate invite link. Create a new or select an existing google spreadsheet as the single source of truth.
- Within a club, schedule meetings (including regularly reocurring ones), rsvp yes/no
- Within a club, add an active next book, track progress (percent or pages), or rate

### Nonfunctional Requirements
- A book club member should be able to use the app *instead* of google sheets directly without disrupting anyone else, even if they don't use the app.
- No friction or duplicates if multiple people add items at the same time.
- Minimize app cost (free tier or serverless services)

### Architecture
- Kotlin/Compose & Swift
- AWS backend if necessary
- 

### Milestones
- Start with android
- 

## Future
- Movies
- TV shows
- Analyze ratings