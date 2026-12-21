# Time Tamer

A Telegram bot that converts time to your local timezone.

The primary instance is available as [@time_tamer_bot](https://t.me/time_tamer_bot),
but feel free to run your own ones if needed.

## Usage

Specify your timezone in Time Tamer's DM (e.g., `Europe/Nicosia`), and subscribe to time translations by submitting
`/translate_time_for_me` in the corresponding group chats.

As soon as the bot knows about your timezone, each time you mention time in
a group chat message, the bot will provide a clarification for it along with
additional translations to local timezones of the chat subscribers.

Put a date immediately before or after a time, for example `tomorrow at 5`, `3 pm yesterday`,
`on Dec 2nd at 7`, `at 5 on Friday`, `послезавтра в 7`, `в 5 10 декабря` or `в пятницу в 3`.
The bot resolves dates in the author's time zone and shows each subscriber's local date.
A weekday means the next occurrence, even if that's a week away. A month and day without a year
means the first matching date on or after today. With no date, the bot only shows times.

## Google Calendar

1. Share a calendar with `scheduler@time-tamer-bot.iam.gserviceaccount.com` and grant **Make changes to events**.
2. Send `/set_calendar` in the group chat. Copy the calendar ID from **Settings → Integrate calendar**
   and paste it in reply to the bot's prompt. The bot confirms with 🤝 or a message.
   If the bot can't add events, check the sharing settings and tap **Retry**. The bot reads the ID
   from your reply each time, so leave that message in the chat until setup succeeds.
   A failed check leaves any previous calendar in place. To try a different ID, send `/set_calendar` again.
3. Tap **Schedule in Google Calendar** under a translation. If the original message included a date,
   the bot schedules the event immediately for that date.
4. If the message only included a time, the bot suggests **Tomorrow?** when that time has already
   passed in the author's time zone and **Today?** otherwise. Tap again to confirm, or reply to the
   translation with a single date such as `tomorrow`, `on Friday`, `10 декабря` or `2027-01-03`.
   The original local time stays the same.

If the bot finds no date or several dates, the button asks for a single date. Reply to the same
translation, even after a bot restart. Tap the prompt for examples.

The bot reacts with 🤝 to a recognized date reply. Once Google Calendar confirms the one-hour
event, the bot removes the button and reacts to its translation with ✍. If Telegram rejects
either reaction, the bot replies to that message with a text confirmation.
The event title is `Event` and the description is `Scheduled by Time Tamer.`

Any group member can set the calendar or schedule an event. Each group has its own setting.
Calendar commands are unavailable in private chats.
Use `/unset_calendar` to disconnect the chat. Existing events stay on the calendar.

### Running the bot

Enable the Google Calendar API in the service account's project. In Railway, set the bot's
`GOOGLE_SERVICE_ACCOUNT_JSON` variable to the entire contents of the scheduler's JSON key.
Keep the `\n` escapes inside `private_key` intact. Use the same environment variable for local runs.
The bot requires this variable at startup.
