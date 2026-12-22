# Time Tamer

A Telegram bot for converting times mentioned in group chats to local timezones.

You can use [@time_tamer_bot](https://t.me/time_tamer_bot) or run your own instance.

## How to Use
### In Bot's DM

```
                           ┌────────┐
                           │ /start │<
                           └────────┘
 ┌─ Time Tamer Bot ───────────────┐
 │ Hey! What's your timezone?     │
>│ Use the TZ identifier column   │
 │ from [this Wikipedia table] as │
 │ the reference                  │
 └─────────────────────────────── ↩
                   ┌────────────────┐
                   │ Europe/Nicosia │<
                   └────────────────┘
 ┌─ Time Tamer Bot ───────────────┐
 │ Done! Send another one to      │
>│ update or /delete_me to remove │
 │ your data.                     │
 └─────────────────────────────── ↩
```

### In a Group Chat

```
           ┌────────────────────────┐
           │ /translate_time_for_me │<
           └────────────────────────┘
                                 🤝🤖
 ┌─ John Doe ─────────────┐
>│ /translate_time_for_me │
 └────────────────────────┘
 🤝🤖
                ┌───────────────────┐
                │ Call me at 19:30? │<
                └───────────────────┘
 ┌─ Time Tamer Bot ────────┐
 │ Europe/Minsk: 8:30 pm   │
>│ Europe/Nicosia: 7:30 pm │
 └──────────────────────── ↩
 ┌─ John Doe ──┐
>│ Sure thing! │
 └─────────────┘
```

## Google Calendar
### In a Group Chat

```
                    ┌───────────────┐
                    │ /set_calendar │<
                    └───────────────┘
 ┌─ Time Tamer Bot ───────────────┐
>│ Paste your Google Calendar ID  │
 │ here. You can find it under    │
 │ Settings → Integrate calendar. │
 └─────────────────────────────── ↩
  ┌─────────────────────────────────┐
  │ ░░░░░@group.calendar.google.com │<
  └──────────────────────────────── ↩
                                 🤝🤖
              ┌─────────────────────┐
              │ So, Wednesday at 7? │<
              └─────────────────────┘
 ┌─ Time Tamer Bot ─────────────────┐
 │ Europe/Minsk: 8:00 pm (Dec 23)   │
>│ Europe/Nicosia: 7:00 pm (Dec 23) │
 └───────────────────────────────── ↩
   │ Schedule in Google Calendar │
   ╰─────────────────────────────╯
```

```
 ┌─ John Doe ─────────────┐
>│ Whenever you're ready! │
 └────────────────────────┘
           ┌────────────────────────┐
           │ Let's have a call at 7 │<
           └────────────────────────┘
 ┌─ Time Tamer Bot ──────────┐
 │ America/Toronto: 12:00 pm │
>│ Europe/Nicosia: 7:00 pm   │
 └────────────────────────── ↩
 ✍🤖
                      ┌─────────────┐
                      │ On Thursday │<
                      └──────────── ↩
                                 🤝🤖
```

In both examples, the bot schedules a one-hour event for the specified date and time.
The event title is `Event`, and the description is `Scheduled by Time Tamer.`

> **Note.** The bot needs permission to create events. Share the calendar with
> `scheduler@time-tamer-bot.iam.gserviceaccount.com` and select **Make changes to events**.

Use `/unset_calendar` to disconnect the calendar from the group chat. Existing events stay on the calendar.
