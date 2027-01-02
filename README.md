# Temperature Average Monitor for Hubitat

A Hubitat Elevation app that averages a group of temperature sensors and sends alerts by Twilio SMS and/or Hubitat notification devices when the average goes above or below limits you set.

**Current version:** 1.5.0 (2027-01-01)

## Features

- Average any number of temperature sensors, with optional exclusion of sensors that stop reporting
- Optional virtual child device showing the live average
- High and/or low limits with hysteresis to prevent repeated alerts at the limit
- Optional alert when any single sensor is below its own limit, even if the average is fine
- Custom alert and back-to-normal messages with placeholders, including per-device values
- Alert window by time of day (overnight OK; hours after midnight count as the day the window opened), days of week and modes
- Delay before the first alert
- Messages per event (1, a set number, or until back to normal), repeat interval and time limit
- Daily message cap per monitor
- Twilio SMS to multiple numbers, from a Twilio number or Messaging Service SID, using an API Key (recommended) or Auth Token
- SMS-friendly text option so alerts are not sent as costlier Unicode SMS
- Failed texts are retried twice (after 1 and 5 minutes), and Twilio is checked to see whether each text was delivered; final failures go to your notification devices
- Alert when any single sensor stops reporting, or when too few are left to monitor, and when they come back
- Settings checks for limits, Twilio SIDs and phone numbers
- Current temperature display: large color-coded average, range bar against your limits, and a tile for each sensor with its last update time
- Test button and live status page

## Installation

**With Hubitat Package Manager:** choose **Install > From a URL** and paste:
`https://raw.githubusercontent.com/rdrivas43/Hubitat-Temperature-Average-Monitor/main/packageManifest.json`

**By hand:**

1. In Hubitat, open **Apps Code → + New App**.
2. Paste the contents of `Temperature_Average_Monitor.groovy`, or click **Import** and use
   `https://raw.githubusercontent.com/rdrivas43/Hubitat-Temperature-Average-Monitor/main/Temperature_Average_Monitor.groovy`,
   then click **Save**.
3. Open **Apps → + Add User App → Temperature Average Monitor**.
4. Install it more than once to monitor separate sensor groups.

## Message placeholders

| Placeholder | Meaning |
|---|---|
| `%label%` | Monitor name |
| `%avg%` | Average temperature |
| `%unit%` | F or C |
| `%status%` | TOO HIGH / TOO LOW / NORMAL |
| `%limit%` | The limit that was crossed |
| `%high%` / `%low%` | Configured limits |
| `%min%` / `%max%` | Lowest / highest reading |
| `%hottest%` / `%coldest%` | Sensor name and temperature |
| `%devices%` | Every sensor with its temperature |
| `%count%` | Number of sensors used in the average |
| `%alertnum%` | Alert number for this event |
| `%duration%` | Minutes out of range |
| `%mode%`, `%time%`, `%date%` | Hub mode, time, date |
| `%temp:Device Name%` | One sensor's temperature |
| `%dev:Device Name:attribute%` | Any attribute, e.g. `%dev:Garage Sensor:battery%` |

## Twilio setup

You need your Twilio **Account SID** and a Twilio phone number (or Messaging Service SID). For credentials, create a Standard **API Key** in the Twilio Console and enter its SID (SK...) and secret; it can be revoked on its own without changing your main Auth Token. The Auth Token also works if you leave the API Key SID blank. Enter phone numbers in E.164 format, e.g. `+15551234567`. Use the **Send test message** button on the Notifications page; any Twilio error appears under "Last result." Delivery is confirmed about a minute later; reopen the page to see it.

## Version history

- **1.5.0** (2027-01-01) – Adds: alert when any single sensor is below its own limit; sensors that have never reported are pointed out; Hubitat Package Manager support. Fix: tapping Done no longer cancels waiting text retries. Checks every 5 minutes instead of every minute while an alert is held
- **1.4.1** (2026-12-27) – Fixes: "reporting again" notices now wait for the alert window and daily cap; a limit that is on but blank shows a warning, and limit fields always show on a new monitor; one failing notification device no longer stops the texts. Colors readable in the hub's dark mode (platform 2.5.3)
- **1.4.0** (2026-12-21) – Fixes: overnight alert windows, unlimited messages when the schedule page was never opened, raising the message limit mid-event, phone numbers in logged Twilio errors, over-long test messages. Adds: retry of failed texts, Twilio delivery check, single-sensor dropout alert, 10-minute grace for sensor notices (which now follow the alert window and daily cap), 180-minute stale default for new monitors, more settings checks, `importUrl`. Less polling and fewer state writes
- **1.3.0** (2026-12-19) – Bug fixes (hysteresis, polling after settings save, stale detection, duplicate alerts), Twilio API Key support, SMS-friendly text, masked numbers in logs, per-recipient results, push fallback when SMS fails, settings validation, sensors-offline alert
- **1.2.0** (2026-12-19) – Current temperature display on the main page (average card, range bar, per-sensor tiles, Refresh button)
- **1.1.0** (2026-12-19) – Messages-per-event setting (replaces repeat toggle), daily message cap, "X of Y" alert count on status page, version info
- **1.0.0** (2026-12-19) – Initial release
