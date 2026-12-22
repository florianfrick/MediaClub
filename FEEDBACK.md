# Feedback

## 12/22/2026

- Home screen should have app name as title instead of "my clubs", a settings cog wheel, make my library into a card at the top, and then the my clubs with buttons and club cards beneath. Draw and show me a quick sketch, just for the positions of these elements mainly to see if you understand.
- The home screen settings should have notifications. At most, the club-specific notifications should be club specific overrides of a user's overall preferences, but for now we don't need that at all from within a club. Remove all four of the options from the triple dot menu in club archive. Club settings should be a cogwheel, notifications an inbox, (not sure best logic to sync with a global inbox). Sign out should be an icon everywhere
- In club archive, meetings should be a card or calendar, not just a button on top bar. Not sure the details need prototype sketches.
- Name of club instead of club archive at top.
- In detailed item view and meeting, it should say the club name at the top by the back arrow, instead of the item name or "meeting".
- When updating book progress, if chapters is selected method, don't show pages and do show the slider.
- In update progress, the percent in parentheses should be on the left of the text so that the pencil is next to "pages" for example. Remove the text that says "drag to set progress..."
- With rating dialog, have the user input from 1-10, but also 5 stars with half star options. This autofills the input with, for example 9.5 if all but half of the last star is filled. Makes it easier to rate on even intervals, but allows the flexibility.
- Revoke and delete an item should be in the edit menu only.
- On the members progress on the item detail page, there shouldn't be a card showing the breakdown or clear progress. If you click on their number, maybe a tooltip with their actual method/progress pops up.
- In the detailed item screen. The questions pop up should be only the custom questions, not like and rating.
- For the calendar add meeting from within a detailed item screen, it should non-optionally link to the book (says at the top that it is linking, no 'Linked Book's radio buttons). Repeating meetings should also be impossible from here. With all the extra space in this screen, the date picker should be open all the time (not hidden behind button). The time picker should not be a toggle and a button, just an optional "Pick a time" button which pops up the time picker and populates the button text with the picked time. The time picker should have three inputs instead of two, where one is an am/pm toggle, so that the hour picker is a regular 12 hour clock. Essentially this is now just a date and time picker, so it should maybe be a dialog instead of a separate screen. Although, maybe it would make sense for the button to show the scheduled meetings too, or the icon be clearly an add to calendar at least. Meeting and target date and regular meetings are kinda ugly throughout the app, as they are dense/empty/non-informative text usually. Maybe brainstorm ideas for this.
- Reduce the number of genres. Old man and the sea has a lot listed...
- For the ongoing page, the height of an item card can be reduced by moving the progress to below the author, instead of being below the cover art. The questions button should be on this screen too, at least when completed (like the dot indicating something can be answered).
- When a user presses unwatched it should instantly switch to watched. Reverse requires confirmation if any rating, heart, or question is in (same logic as eyeball, which can be removed because this replaced it.
- It is too easy to swipe to hide a card from ongoing. either way reduce to sensitivity, 

## Open feedback / needs info

- Brainstorm Club Archive layouts and what information it should show.
- Don't see chapters on many books
- How might you show searches as user types without being expensive

## Acknowledged / needs design or implementation work

- Slow to launch: cache the library locally (network-only today; only auth tokens persist).
- Slow to load library on launch.
