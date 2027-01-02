/**
 *  Temperature Average Monitor
 *
 *  Averages a group of temperature sensors and alerts (Twilio SMS and/or Hubitat
 *  notification devices) when the average goes above or below set limits.
 *
 *  Features
 *   - Pick any number of temperature sensors; optional stale-sensor exclusion
 *   - Optional virtual child device that shows the live average
 *   - High / low limits with hysteresis (prevents flapping at the limit)
 *   - Fully custom alert + back-to-normal messages with placeholders
 *   - Alert window: time of day, days of week, modes
 *   - Delay before first alert, repeat interval, repeat duration, max alerts
 *   - Twilio SMS to multiple numbers (From number or Messaging Service SID)
 *   - Test button and live status page
 *
 *  Install: Hubitat > Apps Code > + New App > paste > Save
 *           Apps > + Add User App > Temperature Average Monitor
 *  Install multiple times for multiple sensor groups.
 *
 *  Version history
 *   1.5.0  2027-01-01  Adds: alert when any single sensor is below its own limit, even if the average is fine;
 *                      sensors that have never reported are pointed out. Fix: tapping Done no longer cancels
 *                      waiting text retries. Lighter: checks every 5 minutes instead of every minute while an
 *                      alert is held by the alert window or daily cap
 *   1.4.1  2026-12-27  Fixes: "reporting again" notices could go out outside the alert window or over the daily cap
 *                      (now held until allowed); a limit switched on but left blank gave no warning, and its field
 *                      could be hidden on a new monitor; one failing notification device could stop the texts.
 *                      Colors readable in the hub's dark mode (platform 2.5.3)
 *   1.4.0  2026-12-21  Fixes: overnight alert windows (incl. day-of-week after midnight); monitors set up without
 *                      opening the schedule page sent unlimited messages; raising the message limit mid-event
 *                      was ignored; full phone numbers could appear in logged Twilio errors; long test messages.
 *                      Adds: retry of failed texts, real Twilio delivery check, alert when a single sensor stops
 *                      reporting, 10-minute grace + daily cap + alert window for sensor notices, new 3-hour stale
 *                      default, more settings checks, importUrl. Lighter: less polling and fewer state writes
 *   1.3.0  2026-12-19  Fixes: hysteresis could hold "high" below the low limit; fast polling lost after
 *                      saving settings mid-alert; steady sensors wrongly marked stale; duplicate alerts
 *                      from simultaneous events (singleThreaded + debounce). Adds: Twilio API Key support,
 *                      SMS-friendly text (avoids costly Unicode SMS), masked phone numbers in logs,
 *                      per-recipient send results, push fallback when SMS fails, settings validation,
 *                      sensors-offline alert
 *   1.2.0  2026-12-19  Current temperature display on main page: large average card, range bar,
 *                      per-sensor tiles with last-update time, Refresh button
 *   1.1.0  2026-12-19  Messages-per-event setting (replaces repeat toggle), daily message cap,
 *                      "X of Y" alert count on status page, version info
 *   1.0.0  2026-12-19  Initial release
 */

String appVersion() { return "1.5.0" }
String appVersionDate() { return "2027-01-01" }

int staleDefault()       { return 180 }             // minutes
long offlineGraceMs()    { return 10 * 60000L }     // how long a sensor problem must last before a notice goes out
List retryDelays()       { return [60, 300] }       // seconds before each retry of a failed text
List deliveryChecks()    { return [60, 300] }       // seconds before each look-up of a text's delivery status

definition(
    name: "Temperature Average Monitor",
    namespace: "rdrcode",
    author: "RDR",
    description: "Averages selected temperature sensors and sends Twilio SMS / push alerts when the average is out of range.",
    category: "Convenience",
    iconUrl: "",
    iconX2Url: "",
    iconX3Url: "",
    importUrl: "https://raw.githubusercontent.com/rdrivas43/Hubitat-Temperature-Average-Monitor/main/Temperature_Average_Monitor.groovy",
    singleInstance: false,
    singleThreaded: true
)

preferences {
    page(name: "mainPage")
    page(name: "sensorsPage")
    page(name: "limitsPage")
    page(name: "schedulePage")
    page(name: "notifyPage")
}

/* ============================================================
 *  PAGES
 * ============================================================ */

def mainPage() {
    dynamicPage(name: "mainPage", title: "<b>Temperature Average Monitor</b>", install: true, uninstall: true) {
        Map r = getReadings()
        if (sensors) {
            section() {
                paragraph displayHtml(r)
                input "btnRefresh", "button", title: "Refresh"
            }
        }
        section() {
            label title: "Name this monitor", required: true, defaultValue: "Temperature Monitor"
        }
        section("<b>Alert status</b>") {
            paragraph statusHtml(r)
        }
        section("<b>Setup</b>") {
            href "sensorsPage",  title: "1. Sensors",                 description: sensorsSummary()
            href "limitsPage",   title: "2. Limits & Messages",       description: limitsSummary()
            href "schedulePage", title: "3. When / How Often / How Long", description: scheduleSummary()
            href "notifyPage",   title: "4. Notifications (Twilio / Push)", description: notifySummary()
        }
        section("<b>Logging</b>") {
            input "txtEnable", "bool", title: "Description text logging", defaultValue: true
            input "logEnable", "bool", title: "Debug logging (turns off after 30 min)", defaultValue: false
        }
        section() {
            paragraph "<small>Temperature Average Monitor v${appVersion()} (${appVersionDate()})</small>"
        }
    }
}

def sensorsPage() {
    dynamicPage(name: "sensorsPage", title: "<b>Sensors</b>") {
        section() {
            input "sensors", "capability.temperatureMeasurement", title: "Temperature sensors to average",
                  multiple: true, required: true, submitOnChange: true
            input "staleMinutes", "number", title: "Ignore a sensor if it hasn't reported in this many minutes (0 = never ignore)",
                  defaultValue: staleDefault(), range: "0..10080", submitOnChange: true
            paragraph "<small>Use a time longer than your slowest sensor's normal check-in. 180 suits most; some battery sensors check in only every few hours.</small>"
            input "minSensors", "number", title: "Minimum valid sensors required to evaluate",
                  defaultValue: 1, range: "1..100", submitOnChange: true
            input "decimals", "enum", title: "Decimal places", options: ["0", "1", "2"], defaultValue: "1"
            input "createChild", "bool", title: "Create a virtual device that shows the average temperature",
                  defaultValue: false
            input "offlineAlert", "bool", title: "Alert when too few sensors are reporting (and when they're back)",
                  defaultValue: true
            input "dropoutAlert", "bool", title: "Alert when any single sensor stops reporting (and when it's back)",
                  defaultValue: true
            paragraph "<small>Sensor notices wait until the problem has lasted 10 minutes, are only sent inside the alert window, and count toward the daily cap.</small>"
            sensorWarnings().each { paragraph "<span style='color:#e0483a'><b>Check:</b> ${it}</span>" }
        }
        if (sensors) {
            section("<b>Current readings</b>") { paragraph readingsHtml(getReadings()) }
        }
    }
}

def limitsPage() {
    String u = "°${location.temperatureScale}"
    dynamicPage(name: "limitsPage", title: "<b>Limits & Messages</b>") {
        section("<b>Limits</b>") {
            input "highEnabled", "bool", title: "Alert when average is ABOVE a limit", defaultValue: true, submitOnChange: true
            if (highOn()) input "highTemp", "decimal", title: "High limit (${u})", required: true, submitOnChange: true
            input "lowEnabled", "bool", title: "Alert when average is BELOW a limit", defaultValue: true, submitOnChange: true
            if (lowOn()) input "lowTemp", "decimal", title: "Low limit (${u})", required: true, submitOnChange: true
            input "hysteresis", "decimal", title: "Hysteresis (${u}) – how far back inside the limit before it counts as normal",
                  defaultValue: 1.0, range: "0..20"
            input "singleLow", "decimal", title: "Also alert when any ONE sensor is below (${u}) – blank = off", required: false, submitOnChange: true
            paragraph "<small>Catches one freezing room that the average hides. Uses the same alert window, delay, repeat and daily cap settings.</small>"
            limitWarnings().each { paragraph "<span style='color:#e0483a'><b>Check:</b> ${it}</span>" }
        }
        section("<b>Alert message</b>") {
            input "alertMessage", "textarea", title: "Out-of-range message", required: true, submitOnChange: true,
                  defaultValue: "ALERT %label%: Average temp is %avg%°%unit% - %status% (limit %limit%°%unit%). %devices%"
            input "recoveryEnabled", "bool", title: "Send a message when the average returns to normal",
                  defaultValue: true, submitOnChange: true
            if (recoveryEnabled != false) {
                input "recoveryMessage", "textarea", title: "Back-to-normal message", submitOnChange: true,
                      defaultValue: "%label%: Average temp back to normal at %avg%°%unit% (out of range %duration% min)."
            }
            paragraph placeholderHelp()
        }
        if (sensors && alertMessage) {
            section("<b>Preview (using current readings)</b>") {
                def r = getReadings()
                String cond = (highOn() ? "high" : (lowOn() ? "low" : "normal"))
                paragraph "<b>Alert:</b> " + escapeHtml(buildMessage(alertMessage, cond, r))
                if (recoveryEnabled && recoveryMessage) {
                    paragraph "<b>Recovery:</b> " + escapeHtml(buildMessage(recoveryMessage, "normal", r))
                }
            }
        }
    }
}

def schedulePage() {
    dynamicPage(name: "schedulePage", title: "<b>When / How Often / How Long</b>") {
        section("<b>When alerts may be sent</b>") {
            paragraph "Leave blank to allow alerts any time. If a problem starts outside the window, the first alert goes out when the window opens (if it's still out of range)."
            input "startTime", "time", title: "From (time of day)", required: false
            input "endTime", "time", title: "Until (time of day) – overnight windows are fine", required: false
            input "days", "enum", title: "Only on these days", multiple: true, required: false,
                  options: ["Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"]
            input "modes", "mode", title: "Only in these modes", multiple: true, required: false
            if ((startTime && !endTime) || (!startTime && endTime)) {
                paragraph "<span style='color:#e0483a'><b>Check:</b> set both a From and an Until time – one alone is ignored.</span>"
            }
        }
        section("<b>Before the first alert</b>") {
            input "delayMinutes", "number", title: "Average must stay out of range this many minutes before alerting (0 = immediately)",
                  defaultValue: 0, range: "0..1440"
        }
        section("<b>How many messages</b>") {
            input "maxAlerts", "number", title: "Messages to send per event, including the first (1 = just one, 0 = keep sending until back to normal)",
                  defaultValue: 3, range: "0..1000", required: true, submitOnChange: true
            input "dailyLimit", "number", title: "Daily cap – most alert messages and sensor notices this monitor may send per day (0 = no cap)",
                  defaultValue: 0, range: "0..1000"
            if (state.dayCount) paragraph "<small>Alert messages sent today: ${state.dayKey == todayKey() ? state.dayCount : 0}</small>"
        }
        if (effectiveMax() != 1) {
            section("<b>How often & for how long</b>") {
                input "repeatMinutes", "number", title: "How often – send the next message every X minutes", defaultValue: 30, range: "1..1440", required: true
                input "durationMinutes", "number", title: "For how long – stop after X minutes from the first message (0 = no time limit)",
                      defaultValue: 0, range: "0..10080"
                paragraph "<small>Messages stop at whichever comes first: the message count, the time limit, or the average returning to normal.</small>"
            }
        }
        section("<b>Back-to-normal message timing</b>") {
            input "recoveryRespectsWindow", "bool", title: "Only send back-to-normal messages inside the alert window",
                  defaultValue: false
            paragraph "<i>A back-to-normal message is only sent if an alert was actually sent for that event.</i>"
        }
    }
}

def notifyPage() {
    dynamicPage(name: "notifyPage", title: "<b>Notifications</b>") {
        section("<b>Twilio SMS</b>") {
            input "twilioEnabled", "bool", title: "Send SMS with Twilio", defaultValue: false, submitOnChange: true
            if (twilioEnabled) {
                input "twilioSid", "text", title: "Account SID (starts with AC)", required: true
                input "twilioKeySid", "text", title: "API Key SID (starts with SK) – recommended; leave blank to use the Auth Token", required: false
                input "twilioToken", "password", title: "API Key Secret (or Auth Token if no API Key)", required: true
                input "twilioFrom", "text", title: "From: Twilio number (+15551234567) or Messaging Service SID (MG...)", required: true
                input "twilioTo", "text", title: "Send to (comma-separated, +1 format): +15551234567, +15559876543", required: true
                input "smsPlain", "bool", title: "SMS-friendly text – drop ° and swap fancy punctuation so texts aren't sent as costlier Unicode SMS",
                      defaultValue: true
                twilioWarnings().each { paragraph "<span style='color:#e0483a'><b>Check:</b> ${it}</span>" }
            }
        }
        section("<b>Hubitat notification devices</b>") {
            input "notifyDevices", "capability.notification", title: "Also send to these devices (e.g. Hubitat mobile app)",
                  multiple: true, required: false
        }
        section("<b>Test</b>") {
            input "btnTest", "button", title: "Send test message"
            if (state.lastSendResult) paragraph "<b>Last result:</b> ${escapeHtml(state.lastSendResult)}"
            if (state.smsResults) {
                paragraph "<small>" + state.smsResults.collect { k, v -> "${escapeHtml(mask(k))}: ${escapeHtml(v)}" }.join("<br>") + "</small>"
                paragraph "<small>Delivery is confirmed about a minute after sending; reopen this page to see it.</small>"
            }
        }
    }
}

/* ============================================================
 *  LIFECYCLE
 * ============================================================ */

def installed() {
    logDebug "installed"
    initialize()
}

def updated() {
    logDebug "updated"
    unsubscribe()
    // Only the timers set up again below. Text retries and delivery checks must survive tapping Done.
    ["evaluate", "debouncedEvaluate", "periodicCheck", "logsOff"].each { unschedule(it) }
    state.repeatsDone = false      // re-check against the limits, which may just have been raised
    initialize()
}

def uninstalled() {
    getChildDevices().each { deleteChildDevice(it.deviceNetworkId) }
}

def initialize() {
    logInfo "Initializing v${appVersion()}"
    ["version", "lastAvg", "sensorsDown"].each { state.remove(it) }     // no longer used
    pruneState()
    if (!state.condition) resetEvent()
    state.fastPoll = false
    if (sensors) subscribe(sensors, "temperature", tempHandler)
    List silent = neverReported()
    if (silent) log.warn "${app.label}: no temperature reading yet from ${silent.join(', ')}"
    manageChild()
    if ((state.condition ?: "normal") != "normal") startFastPoll()   // keep repeats on time after a settings save mid-alert
    runEvery5Minutes("evaluate")      // catches stale sensors & window changes
    if (logEnable) runIn(1800, "logsOff")
    evaluate()
}

// Drop saved entries for phone numbers and sensors that are no longer selected
private void pruneState() {
    List to = recipients()
    List ids = sensors?.collect { it.id.toString() } ?: []
    if (state.smsResults) state.smsResults = state.smsResults.findAll { k, v -> k in to }
    if (state.dropped)    state.dropped    = state.dropped.findAll { k, v -> k in ids }
    if (state.coldSensors) state.coldSensors = state.coldSensors.findAll { k, v -> k in ids }
    if (state.dropDays)   state.dropDays   = state.dropDays.findAll { k, v -> k in ids }
}

def logsOff() {
    log.warn "${app.label}: debug logging disabled"
    app.updateSetting("logEnable", [value: "false", type: "bool"])
}

def appButtonHandler(String btn) {
    if (btn == "btnRefresh") {
        evaluate()   // page re-renders with fresh readings after the button press
        return
    }
    if (btn == "btnTest") {
        def r = getReadings()
        String cond = (r.avg != null) ? determineCondition(r.avg, false) : "normal"
        String tpl = alertMessage ?: "%label%: average %avg%°%unit%"
        String msg = "TEST - " + buildMessage(tpl, cond == "normal" ? (highOn() ? "high" : "low") : cond, r)
        state.lastSendResult = "Sending test..."
        sendAll(msg)
    }
}

/* ============================================================
 *  EVENT / EVALUATION
 * ============================================================ */

def tempHandler(evt) {
    logDebug "${evt.displayName} temperature: ${evt.value}"
    runIn(2, "debouncedEvaluate", [overwrite: true])   // coalesce bursts when several sensors report together
}

def debouncedEvaluate() {
    evaluate()
}

def periodicCheck() {
    evaluate()
}

def evaluate() {
    Map r = getReadings()
    updateChild(r)

    if (!sensors) return
    checkSingles(r)
    int needed = (minSensors ?: 1) as int
    if (r.avg == null || r.valid.size() < needed) {
        handleTooFewSensors(r, needed)
        return
    }
    if (state.downSince || state.downAlerted) handleSensorsBack(r)
    checkDropouts(r)

    String prev = state.condition ?: "normal"
    String cond = determineCondition(r.avg, true)

    if (cond != prev) {
        if (cond == "normal") {
            handleRecovery(prev, r)
            return
        }
        // New excursion (or flipped directly high <-> low)
        logInfo "Average ${fmt(r.avg)}°${location.temperatureScale} is ${statusWord(cond)}"
        state.condition = cond
        state.outSince = now()
        state.alertCount = 0
        state.firstAlertAt = null
        state.lastAlertAt = null
        state.repeatsDone = false
        startFastPoll()
    }

    if (cond != "normal") checkAlert(cond, r)
}

private void handleTooFewSensors(Map r, int needed) {
    logDebug "Not enough valid sensors (${r.valid.size()}/${needed}); skipping evaluation"
    long n = now()
    if (!state.downSince) {
        state.downSince = n       // downAlerted stays set if a "reporting again" notice is still waiting
        log.warn "${app.label}: only ${r.valid.size()} of ${needed} required sensors reporting"
    }
    if (offlineAlert == false || state.downAlerted) return
    if (n - (state.downSince as long) < offlineGraceMs() - 5000L) return
    if (!inWindow() || dailyCapReached()) return
    state.downAlerted = true
    countMessage()
    String names = r.all.findAll { it.stale }.collect { it.name }.join(", ")
    sendAll("${app.label}: only ${r.valid.size()} of ${needed} required temperature sensors are reporting. Monitoring paused." +
            (names ? " Not reporting: ${names}." : ""))
}

private void handleSensorsBack(Map r) {
    if (state.downSince) {
        state.remove("downSince")
        logInfo "Enough sensors reporting again"
    }
    boolean told = state.downAlerted
    if (told && offlineAlert != false && (!inWindow() || dailyCapReached())) return    // held until it may be sent
    state.remove("downAlerted")
    if (told && offlineAlert != false) {
        countMessage()
        sendAll("${app.label}: sensors reporting again. Average ${fmt(r.avg)} ${location.temperatureScale}.")
    }
}

// Notices for individual sensors that drop out while the rest keep the average going.
// At most one notice per sensor per day, so a sensor hovering around the stale limit can't flood you.
private void checkDropouts(Map r) {
    Map dropped = (state.dropped ?: [:]) as Map
    List stale = r.all.findAll { it.stale }
    if (!dropped && !stale) return

    long n = now()
    String today = todayKey()
    Map days = (state.dropDays ?: [:]) as Map
    boolean changed = false
    boolean canSend = inWindow() && !dailyCapReached()
    boolean maySend = dropoutAlert != false && canSend

    List due = []
    stale.each { s ->
        if (!dropped[s.id]) {
            dropped[s.id] = [name: s.name, since: n, told: false]
            changed = true
            log.warn "${app.label}: ${s.name} stopped reporting; leaving it out of the average"
        }
        Map rec = dropped[s.id] as Map
        if (maySend && !rec.told && days[s.id] != today && n - (rec.since as long) >= offlineGraceMs() - 5000L) {
            rec.told = true
            days[s.id] = today
            changed = true
            due << "${s.name} (last seen ${timeAgo(s.updated)})"
        }
    }

    List staleIds = stale.collect { it.id }
    List back = []
    dropped.keySet().findAll { !(it in staleIds) }.each { id ->
        Map rec = dropped[id] as Map
        if (rec.told && dropoutAlert != false && !canSend) return      // notice held until it may be sent
        logInfo "${rec.name} is reporting again"
        if (rec.told) back << rec.name
        dropped.remove(id)
        changed = true
    }

    if (changed) {
        state.dropped = dropped
        state.dropDays = days
    }
    if (due) {
        countMessage()
        sendAll("${app.label}: not reporting: ${due.join(', ')}. Average now uses ${r.valid.size()} sensor(s).")
    }
    if (back && dropoutAlert != false) {
        countMessage()
        sendAll("${app.label}: reporting again: ${back.join(', ')}.")
    }
}

// Each sensor against its own low limit, so a cold room can't hide behind a normal average
private void checkSingles(Map r) {
    Map cold = (state.coldSensors ?: [:]) as Map
    if (settings.singleLow == null) {
        if (cold) state.remove("coldSensors")
        return
    }
    BigDecimal limit = settings.singleLow as BigDecimal
    BigDecimal back = limit + ([(hysteresis ?: 0) as BigDecimal, 0.5G].max() as BigDecimal)
    String u = location.temperatureScale
    long n = now()
    boolean changed = false
    List due = [], over = []
    r.valid.each { s ->                       // a sensor that went silent keeps its entry until it reports again
        Map rec = cold[s.id] as Map
        if (s.temp < limit) {
            if (!rec) {
                rec = [name: s.name, since: n, count: 0, last: 0]
                cold[s.id] = rec
                changed = true
                logInfo "${s.name} is ${fmt(s.temp)}°${u}, below its limit of ${fmt(limit)}°${u}"
            }
            if (singleDue(rec, n)) due << s
        } else if (rec && s.temp >= back) {
            if ((rec.count as int) > 0) over << s
            cold.remove(s.id)
            changed = true
            logInfo "${s.name} is back to ${fmt(s.temp)}°${u}"
        }
    }
    if (due && inWindow() && !dailyCapReached()) {
        due.each { s ->
            cold[s.id].count = (cold[s.id].count as int) + 1
            cold[s.id].last = n
        }
        changed = true
        countMessage()
        sendAll("${app.label}: TOO COLD: ${due.collect { "${it.name} ${fmt(it.temp)}°${u}" }.join(', ')} (limit ${fmt(limit)}°${u}).".toString())
    }
    if (over && recoveryEnabled != false && (!recoveryRespectsWindow || inWindow())) {
        sendAll("${app.label}: back above the limit: ${over.collect { "${it.name} ${fmt(it.temp)}°${u}" }.join(', ')}.".toString())
    }
    if (changed) state.coldSensors = cold
}

private boolean singleDue(Map rec, long n) {
    int count = rec.count as int, max = effectiveMax()
    if (count == 0) return n - (rec.since as long) >= ((delayMinutes ?: 0) as long) * 60000L
    return (max == 0 || count < max) && n - (rec.last as long) >= ((repeatMinutes ?: 30) as long) * 60000L - 5000L
}

private String determineCondition(BigDecimal avg, boolean useHysteresis) {
    BigDecimal h = useHysteresis ? ((hysteresis ?: 0) as BigDecimal) : 0G
    String cur = state.condition ?: "normal"
    BigDecimal hi = (highOn() && highTemp != null) ? (highTemp as BigDecimal) : null
    BigDecimal lo = (lowOn() && lowTemp != null) ? (lowTemp as BigDecimal) : null
    // Hard limits first, so a large hysteresis can never hold "high" below the low limit (or vice versa)
    if (hi != null && avg > hi) return "high"
    if (lo != null && avg < lo) return "low"
    if (hi != null && cur == "high" && avg > (hi - h)) return "high"
    if (lo != null && cur == "low" && avg < (lo + h)) return "low"
    return "normal"
}

private void checkAlert(String cond, Map r) {
    long n = now()
    long outSince = (state.outSince ?: n) as long
    long delayMs = ((delayMinutes ?: 0) as long) * 60000L

    if (n - outSince < delayMs) {
        logDebug "Waiting for delay (${((delayMs - (n - outSince)) / 1000) as int}s left)"
        return
    }
    if (!inWindow()) {
        logDebug "Outside alert window; alert held"
        stopFastPoll()     // the 5-minute check notices when the window opens
        return
    }

    int count = (state.alertCount ?: 0) as int
    if (dailyCapReached()) {
        logDebug "Daily cap of ${dailyLimit} reached; alert held"
        stopFastPoll()
        return
    }
    if (!state.repeatsDone) startFastPoll()
    if (count == 0) {
        sendAlert(cond, r)
        return
    }
    if (state.repeatsDone) return

    int max = effectiveMax()
    long durMs = ((durationMinutes ?: 0) as long) * 60000L
    long first = (state.firstAlertAt ?: n) as long

    if ((max > 0 && count >= max) || (durMs > 0 && n - first >= durMs)) {
        state.repeatsDone = true
        stopFastPoll()     // sensor events and the 5-minute check are enough to catch the recovery
        logInfo "Repeat limit reached; no more alerts until the average returns to normal"
        return
    }

    long repeatMs = ((repeatMinutes ?: 30) as long) * 60000L
    long last = (state.lastAlertAt ?: 0) as long
    if (n - last >= repeatMs - 5000L) {   // small tolerance for 1-minute polling
        sendAlert(cond, r)
    }
}

private void sendAlert(String cond, Map r) {
    String msg = buildMessage(alertMessage ?: "", cond, r)
    long n = now()
    state.alertCount = ((state.alertCount ?: 0) as int) + 1
    state.lastAlertAt = n
    if (!state.firstAlertAt) state.firstAlertAt = n
    countMessage()
    logInfo "Sending alert #${state.alertCount}: ${msg}"
    sendAll(msg)
}

private void countMessage() {
    String key = todayKey()
    state.dayCount = (state.dayKey == key ? ((state.dayCount ?: 0) as int) : 0) + 1
    state.dayKey = key
}

private void handleRecovery(String prev, Map r) {
    int count = (state.alertCount ?: 0) as int
    logInfo "Average ${fmt(r.avg)}°${location.temperatureScale} is back to normal (was ${statusWord(prev)})"
    if (count > 0 && recoveryEnabled && recoveryMessage && (!recoveryRespectsWindow || inWindow())) {
        String msg = buildMessage(recoveryMessage, "normal", r)   // built before reset so %duration% works
        sendAll(msg)
    }
    resetEvent()
    stopFastPoll()
}

private void resetEvent() {
    state.condition = "normal"
    state.outSince = null
    state.alertCount = 0
    state.firstAlertAt = null
    state.lastAlertAt = null
    state.repeatsDone = false
}

// Messages per event. A blank setting means the schedule page was never opened: use the old "repeat" toggle
// if this monitor has one, otherwise the default shown on that page.
private int effectiveMax() {
    if (settings.maxAlerts != null) return settings.maxAlerts as int
    if (settings.repeatEnabled != null) return settings.repeatEnabled ? 0 : 1
    return 3
}

private String todayKey() { new Date().format("yyyy-MM-dd", location.timeZone) }

private boolean dailyCapReached() {
    int cap = (dailyLimit ?: 0) as int
    if (cap <= 0) return false
    int sent = state.dayKey == todayKey() ? ((state.dayCount ?: 0) as int) : 0
    return sent >= cap
}

private void startFastPoll() {
    if (!state.fastPoll) {
        runEvery1Minute("periodicCheck")
        state.fastPoll = true
    }
}

private void stopFastPoll() {
    if (!state.fastPoll) return
    unschedule("periodicCheck")
    state.fastPoll = false
}

// Compares clock times only, so windows can cross midnight. The hours after midnight belong to the day
// the window opened: a Friday 10 PM - 6 AM window runs until 6 AM Saturday.
private boolean inWindow() {
    if (modes && !(location.mode in modes)) return false
    TimeZone tz = location.timeZone
    Date dayDate = new Date(now())
    if (startTime && endTime) {
        String from = toDateTime(startTime).format("HHmm", tz)
        String until = toDateTime(endTime).format("HHmm", tz)
        String cur = dayDate.format("HHmm", tz)
        if (from < until && (cur < from || cur >= until)) return false
        if (from > until) {
            if (cur < from && cur >= until) return false
            if (cur < until) dayDate = dayDate - 1
        }
    }
    return !days || (dayDate.format("EEEE", tz) in days)
}

/* ============================================================
 *  READINGS
 * ============================================================ */

private long staleLimit() { (settings.staleMinutes != null ? settings.staleMinutes : staleDefault()) as long }

private Map getReadings() {
    List all = []
    long staleMs = staleLimit() * 60000L
    sensors?.each { d ->
        def t = d.currentValue("temperature")
        if (t == null) return
        // Many drivers skip events when the value doesn't change, so a steady sensor's last temperature
        // event can be hours old. Use the device's last activity (any report) for staleness instead.
        Date seen = null
        try { seen = d.getLastActivity() } catch (e) { }
        if (!seen) seen = d.currentState("temperature")?.date
        boolean stale = staleMs > 0 && seen && (now() - seen.time) > staleMs
        all << [id: d.id.toString(), name: d.displayName, temp: (t as BigDecimal), stale: stale, updated: seen]
    }
    List valid = all.findAll { !it.stale }
    BigDecimal avg = null
    Map hottest = null, coldest = null
    if (valid) {
        avg = (valid.sum { it.temp } as BigDecimal) / valid.size()
        hottest = valid.max { it.temp }
        coldest = valid.min { it.temp }
    }
    return [all: all, valid: valid, avg: avg,
            max: hottest?.temp, min: coldest?.temp,
            hottest: hottest, coldest: coldest]
}

/* ============================================================
 *  MESSAGES
 * ============================================================ */

private String buildMessage(String template, String cond, Map r) {
    if (!template) return ""
    String u = location.temperatureScale
    TimeZone tz = location.timeZone
    Date d = new Date()

    BigDecimal limit = cond == "high" ? (highTemp as BigDecimal) : (cond == "low" ? (lowTemp as BigDecimal) : null)
    String devs = r.all.collect { "${it.name}: ${fmt(it.temp)}°${u}${it.stale ? ' (stale)' : ''}" }.join(", ")
    long outSince = (state.outSince ?: 0) as long
    String dur = outSince ? (((now() - outSince) / 60000L) as long).toString() : "0"

    Map vals = [
        "%label%"   : app.label,
        "%avg%"     : fmt(r.avg),
        "%unit%"    : u,
        "%status%"  : statusWord(cond),
        "%limit%"   : fmt(limit),
        "%high%"    : fmt(highTemp as BigDecimal),
        "%low%"     : fmt(lowTemp as BigDecimal),
        "%min%"     : fmt(r.min),
        "%max%"     : fmt(r.max),
        "%hottest%" : r.hottest ? "${r.hottest.name} (${fmt(r.hottest.temp)}°${u})" : "n/a",
        "%coldest%" : r.coldest ? "${r.coldest.name} (${fmt(r.coldest.temp)}°${u})" : "n/a",
        "%devices%" : devs,
        "%count%"   : r.valid.size().toString(),
        "%alertnum%": (((state.alertCount ?: 0) as int) + 1).toString(),
        "%duration%": dur,
        "%mode%"    : location.mode,
        "%time%"    : d.format("h:mm a", tz),
        "%date%"    : d.format("MMM d, yyyy", tz)
    ]

    String msg = template
    vals.each { k, v -> msg = msg.replace(k, v == null ? "" : v.toString()) }

    // %temp:Device Name%  -> that sensor's temperature
    msg = msg.replaceAll(/%temp:([^%]+)%/) { String full, String name ->
        def dev = findSensor(name)
        def t = dev?.currentValue("temperature")
        t != null ? fmt(t as BigDecimal) : "n/a"
    }
    // %dev:Device Name:attribute%  -> any attribute (battery, humidity, etc.)
    msg = msg.replaceAll(/%dev:([^%:]+):([^%]+)%/) { String full, String name, String attr ->
        def dev = findSensor(name)
        def v = dev?.currentValue(attr.trim())
        v != null ? v.toString() : "n/a"
    }

    return clip(msg)
}

// Twilio rejects messages over 1600 characters
private String clip(String s) { (s && s.length() > 1600) ? s.substring(0, 1597) + "..." : s }

private findSensor(String name) {
    String n = name?.trim()?.toLowerCase()
    return sensors?.find { it.displayName?.toLowerCase() == n || it.name?.toLowerCase() == n }
}

private String statusWord(String cond) {
    switch (cond) {
        case "high": return "TOO HIGH"
        case "low":  return "TOO LOW"
        default:     return "NORMAL"
    }
}

private String fmt(BigDecimal v) {
    if (v == null) return "n/a"
    int dec = (decimals ?: "1") as int
    return v.setScale(dec, BigDecimal.ROUND_HALF_UP).toPlainString()
}

private String placeholderHelp() {
    return """<small><b>Placeholders</b><br>
%label% monitor name &nbsp;|&nbsp; %avg% average &nbsp;|&nbsp; %unit% F/C &nbsp;|&nbsp; %status% TOO HIGH / TOO LOW / NORMAL<br>
%limit% limit that was crossed &nbsp;|&nbsp; %high% / %low% limits &nbsp;|&nbsp; %min% / %max% lowest / highest reading<br>
%hottest% / %coldest% sensor name + temp &nbsp;|&nbsp; %devices% every sensor with its temp &nbsp;|&nbsp; %count% sensors used<br>
%alertnum% alert number for this event &nbsp;|&nbsp; %duration% minutes out of range &nbsp;|&nbsp; %mode% &nbsp;|&nbsp; %time% &nbsp;|&nbsp; %date%<br>
%temp:Device Name% one sensor's temp &nbsp;|&nbsp; %dev:Device Name:attribute% any attribute, e.g. %dev:Garage Sensor:battery%</small>"""
}

/* ============================================================
 *  NOTIFICATIONS
 * ============================================================ */

private void sendAll(String msg) {
    if (!msg) return
    msg = clip(msg)
    pushAll(msg)
    if (twilioEnabled) {
        sendTwilio(smsPlain != false ? clip(smsText(msg)) : msg)
    } else if (notifyDevices) {
        state.lastSendResult = "Sent to notification devices at ${new Date().format('MMM d h:mm a', location.timeZone)}"
    } else {
        state.lastSendResult = "No notification method configured"
        log.warn "${app.label}: no notification method configured"
    }
}

// A problem with one device must not stop the others, or the texts that follow
private void pushAll(String msg) {
    notifyDevices?.each { d ->
        try { d.deviceNotification(msg) } catch (e) { log.warn "${app.label}: notification to ${d.displayName} failed: ${e.message}" }
    }
}

private void sendTwilio(String msg) {
    if (!twilioReady()) {
        log.warn "${app.label}: Twilio settings incomplete"
        state.lastSendResult = "Twilio settings incomplete"
        return
    }
    recipients().each { String to -> postSms([to: to, msg: msg, tries: 0]) }
}

private boolean twilioReady() { twilioSid && twilioToken && twilioFrom && recipients() }

private List recipients() { (twilioTo?.split(",")*.trim()?.findAll { it } ?: []).unique() }

private Map twilioRequest(String path) {
    String sid = twilioSid.trim()
    String user = twilioKeySid?.trim() ?: sid      // API Key SID if provided, else Account SID
    String auth = "${user}:${twilioToken.trim()}".bytes.encodeBase64().toString()
    return [
        uri        : "https://api.twilio.com/2010-04-01/Accounts/${sid}/${path}",
        headers    : [Authorization: "Basic ${auth}"],
        contentType: "application/json",
        timeout    : 20
    ]
}

// job: to, msg, tries (retries used so far)
private void postSms(Map job) {
    String from = twilioFrom.trim()
    String fromParam = from.startsWith("MG") ? "MessagingServiceSid" : "From"
    Map params = twilioRequest("Messages.json")
    params.requestContentType = "application/x-www-form-urlencoded"
    params.body = "To=${enc(job.to)}&${fromParam}=${enc(from)}&Body=${enc(job.msg)}".toString()
    logDebug "Twilio -> ${mask(job.to)}"
    asynchttpPost("twilioResponse", params, job)
}

def retrySms(Map job) {
    if (!twilioEnabled || !twilioReady() || !(job.to in recipients())) return     // settings changed meanwhile
    logInfo "Retrying SMS to ${mask(job.to)}"
    postSms(job)
}

def twilioResponse(resp, data) {
    int code = (resp.status ?: 0) as int
    String to = mask(data.to)
    if (code in [200, 201]) {
        String msgSid = null
        try { msgSid = resp.getJson()?.sid } catch (e) { logDebug "Couldn't read Twilio's reply: ${e}" }
        logInfo "SMS to ${to} accepted by Twilio"
        smsResult(data.to, "accepted, checking delivery", "SMS to ${to} accepted by Twilio")
        // Accepted isn't delivered: Twilio or the carrier can still block it, so look up the outcome shortly
        if (msgSid) runIn(deliveryChecks()[0] as int, "checkDelivery",
                          [overwrite: false, data: [to: data.to, msg: data.msg, sid: msgSid, checks: 1]])
        return
    }

    String err = twilioError(resp)
    int tries = (data.tries ?: 0) as int
    // 408 is also what a hub without internet gets. A rare duplicate text beats a missed alert.
    boolean temporary = code == 0 || code == 408 || code == 429 || code >= 500
    if (temporary && tries < retryDelays().size()) {
        int wait = retryDelays()[tries] as int
        log.warn "${app.label}: Twilio error ${code} sending to ${to}: ${err}. Retrying in ${wait} seconds"
        smsResult(data.to, "failed (HTTP ${code}), retrying", "Twilio error ${code} to ${to}, retrying")
        runIn(wait, "retrySms", [overwrite: false, data: [to: data.to, msg: data.msg, tries: tries + 1]])
        return
    }
    smsFailed(data, "HTTP ${code}: ${err}")
}

def checkDelivery(Map job) {
    if (!twilioReady()) return
    asynchttpGet("deliveryResponse", twilioRequest("Messages/${job.sid}.json"), job)
}

def deliveryResponse(resp, data) {
    String to = mask(data.to)
    int checks = (data.checks ?: 1) as int
    Map m = [:]
    if (resp.status == 200) {
        try { m = (resp.getJson() ?: [:]) as Map } catch (e) { logDebug "Couldn't read delivery status: ${e}" }
    }
    if (m.status == "delivered") {
        logInfo "SMS to ${to} delivered"
        smsResult(data.to, "delivered", "SMS to ${to} delivered")
    } else if (m.status in ["failed", "undelivered"]) {
        String hint = (m.error_code?.toString() == "30034") ? " - this Twilio number isn't registered for US texting (A2P 10DLC)" : ""
        smsFailed(data, "${m.status}, Twilio error ${m.error_code ?: 'unknown'}${hint}")
    } else if (checks < deliveryChecks().size()) {
        runIn(deliveryChecks()[checks] as int, "checkDelivery",
              [overwrite: false, data: [to: data.to, msg: data.msg, sid: data.sid, checks: checks + 1]])
    } else {
        String why = m.status ? "Twilio status: ${m.status}" : "lookup returned HTTP ${resp.status}"
        logDebug "SMS to ${to}: delivery not confirmed (${why})"
        smsResult(data.to, "accepted, delivery not confirmed (${why})", "SMS to ${to} accepted, delivery not confirmed")
    }
}

// Final failure: record it and make sure it doesn't go unnoticed
private void smsFailed(data, String reason) {
    String to = mask(data.to)
    log.error "${app.label}: SMS to ${to} failed (${reason})"
    smsResult(data.to, "FAILED (${reason})", "SMS to ${to} FAILED (${reason})")
    pushAll(clip("${app.label}: SMS to ${to} failed (${reason}). Message: ${data.msg}"))
}

private void smsResult(String to, String result, String summary) {
    String stamp = new Date().format("MMM d h:mm a", location.timeZone)
    Map results = (state.smsResults ?: [:]) as Map
    results[to] = "${result} – ${stamp}".toString()
    state.smsResults = results
    state.lastSendResult = "${summary} at ${stamp}".toString()
}

// Twilio's error text can contain full phone numbers, so mask them before logging
private String twilioError(resp) {
    String err = ""
    try { err = resp.getErrorData() } catch (e) { }
    if (!err) {
        try { err = resp.getErrorMessage() } catch (e) { }
    }
    return (err ?: "no details").replaceAll(/(?:\+|%2B)\d{3,11}(\d{4})/, '***$1')
}

private String mask(String phone) {
    if (!phone) return ""
    String p = phone.trim()
    return p.length() > 4 ? "***" + p[-4..-1] : p
}

// Swap characters outside the GSM-7 SMS alphabet; one such character makes Twilio send the whole text as UCS-2
private String smsText(String s) {
    if (!s) return s
    return s.replace("°", "").replace("\u2013", "-").replace("\u2014", "-").replace("\u2022", "-")
            .replace("\u2018", "'").replace("\u2019", "'").replace("\u201C", '"').replace("\u201D", '"')
            .replace("\u2026", "...").replace("\u00A0", " ")
}

private List neverReported() {
    return (sensors ?: []).findAll { it.currentValue("temperature") == null }.collect { it.displayName }
}

private List sensorWarnings() {
    List w = []
    List silent = neverReported()
    if (silent) w << "no temperature reading yet from ${escapeHtml(silent.join(', '))}; not in the average."
    if (sensors && staleLimit() == 0) {
        w << "sensors are never ignored, so one with a dead battery keeps its last reading in the average and no sensor notices are sent. 180 minutes is a good starting point."
    }
    if (sensors && ((minSensors ?: 1) as int) > sensors.size()) {
        w << "the minimum number of sensors is higher than the number selected, so monitoring stays paused."
    }
    return w
}

// The toggles default to on, and a new monitor has no saved value until its page is submitted
private boolean highOn() { return highEnabled != false }
private boolean lowOn()  { return lowEnabled != false }

private List limitWarnings() {
    List w = []
    if (highOn() && highTemp == null) w << "the high alert is on but has no limit, so it can't trigger."
    if (lowOn() && lowTemp == null) w << "the low alert is on but has no limit, so it can't trigger."
    if (highOn() && lowOn() && highTemp != null && lowTemp != null && (highTemp as BigDecimal) <= (lowTemp as BigDecimal)) {
        w << "the high limit must be above the low limit."
    }
    if (highOn() && lowOn() && highTemp != null && lowTemp != null && hysteresis &&
        (hysteresis as BigDecimal) >= ((highTemp as BigDecimal) - (lowTemp as BigDecimal))) {
        w << "hysteresis is as large as the gap between the limits; use a smaller value."
    }
    if (!highOn() && !lowOn() && settings.singleLow == null) w << "no limits are turned on, so no alerts will be sent."
    return w
}

private List twilioWarnings() {
    List w = []
    if (twilioSid && !(twilioSid.trim() ==~ /AC[0-9a-fA-F]{32}/)) w << "Account SID should be AC followed by 32 characters."
    if (twilioKeySid && !(twilioKeySid.trim() ==~ /SK[0-9a-fA-F]{32}/)) w << "API Key SID should be SK followed by 32 characters."
    if (twilioFrom && !(twilioFrom.trim() ==~ /\+[1-9]\d{6,14}/ || twilioFrom.trim() ==~ /MG[0-9a-fA-F]{32}/)) {
        w << "From should be a number like +15551234567 or a Messaging Service SID (MG...)."
    }
    recipients().each { n ->
        if (!(n ==~ /\+[1-9]\d{6,14}/)) w << "'${escapeHtml(n)}' isn't in +15551234567 format."
    }
    return w
}

private String enc(String s) { URLEncoder.encode(s ?: "", "UTF-8") }

/* ============================================================
 *  CHILD DEVICE
 * ============================================================ */

private String childDni() { "TAM-${app.id}" }

private void manageChild() {
    def child = getChildDevice(childDni())
    if (createChild && !child) {
        try {
            addChildDevice("hubitat", "Virtual Temperature Sensor", childDni(),
                           [label: "${app.label} Average", isComponent: false])
            logInfo "Created child device '${app.label} Average'"
        } catch (e) {
            log.error "${app.label}: could not create child device: ${e}"
        }
    } else if (!createChild && child) {
        deleteChildDevice(childDni())
    }
}

private void updateChild(Map r) {
    if (!createChild || r.avg == null) return
    def child = getChildDevice(childDni())
    if (!child) return
    BigDecimal v = new BigDecimal(fmt(r.avg))
    if (child.currentValue("temperature") as BigDecimal != v) child.setTemperature(v)
}

/* ============================================================
 *  UI HELPERS
 * ============================================================ */

private String statusHtml(Map r) {
    if (!sensors) return "<i>No sensors selected yet.</i>"
    String u = location.temperatureScale
    String cond = state.condition ?: "normal"
    String color = cond == "normal" ? "#27925a" : "#e0483a"
    TimeZone tz = location.timeZone
    String s = "<b>Average:</b> ${fmt(r.avg)}°${u} &nbsp; <b>Status:</b> <span style='color:${color}'>${statusWord(cond)}</span>"
    s += "<br><b>Alert window open now:</b> ${inWindow() ? 'Yes' : 'No'}"
    if (state.downSince) s += "<br><span style='color:#e0483a'><b>Too few sensors reporting – monitoring paused</b></span>"
    (sensorWarnings() + limitWarnings() + (twilioEnabled ? twilioWarnings() : [])).each { s += "<br><span style='color:#e0483a'><b>Check:</b> ${it}</span>" }
    if (state.coldSensors) s += "<br><span style='color:#e0483a'><b>Too cold:</b> ${escapeHtml(state.coldSensors.values()*.name.join(', '))}</span>"
    if (cond != "normal") {
        int max = effectiveMax()
        s += "<br><b>Alerts sent this event:</b> ${state.alertCount ?: 0}" + (max > 0 ? " of ${max}" : " (no limit)")
        if (state.lastAlertAt) s += " – last ${new Date(state.lastAlertAt as long).format('MMM d h:mm a', tz)}"
        if (state.repeatsDone) s += "<br><i>Message limit reached</i>"
        if (dailyCapReached()) s += "<br><i>Daily cap reached</i>"
    }
    return s
}

/* ---------- Current temperature display ---------- */

private String displayHtml(Map r) {
    String u = "°${location.temperatureScale}"
    String cond = state.condition ?: "normal"
    Map colors = [normal: "#2e7d32", high: "#c62828", low: "#1565c0"]
    String c = colors[cond] ?: "#2e7d32"
    TimeZone tz = location.timeZone

    String avgTxt = r.avg != null ? "${fmt(r.avg)}${u}" : "--"
    List limits = []
    if (lowOn() && lowTemp != null) limits << "Low limit ${fmt(lowTemp as BigDecimal)}${u}"
    if (highOn() && highTemp != null) limits << "High limit ${fmt(highTemp as BigDecimal)}${u}"

    String h = "<div style='font-family:sans-serif;max-width:640px'>"
    // Big average card
    h += "<div style='background:${c};color:#fff;border-radius:14px;padding:16px 20px;text-align:center'>"
    h += "<div style='font-size:14px;opacity:.9'>${escapeHtml(app.label ?: 'Average')}</div>"
    h += "<div style='font-size:54px;font-weight:bold;line-height:1.1'>${avgTxt}</div>"
    h += "<div style='font-size:13px;letter-spacing:1px'>AVERAGE &bull; ${statusWord(cond)}</div>"
    if (r.min != null) {
        h += "<div style='font-size:13px;margin-top:6px;opacity:.9'>Range ${fmt(r.min)}${u} – ${fmt(r.max)}${u} &bull; ${r.valid.size()} sensor(s)</div>"
    }
    if (limits) h += "<div style='font-size:12px;opacity:.85'>${limits.join(' &nbsp;|&nbsp; ')}</div>"
    h += "</div>"

    // Range bar
    String bar = rangeBarHtml(r.avg)
    if (bar) h += bar

    // Sensor tiles
    h += "<div style='display:flex;flex-wrap:wrap;gap:8px;margin-top:10px'>"
    r.all.each { s ->
        String border = "rgba(128,128,128,.5)"
        String tag = ""
        if (s.stale) { border = "#f9a825"; tag = "stale – ignored" }
        else if (r.valid.size() > 1 && s.name == r.hottest?.name) { border = "#c62828"; tag = "warmest" }
        else if (r.valid.size() > 1 && s.name == r.coldest?.name) { border = "#1565c0"; tag = "coldest" }
        h += "<div style='flex:1 1 140px;border:2px solid ${border};border-radius:10px;padding:8px 10px'>"
        h += "<div style='font-size:12px;opacity:.75;white-space:nowrap;overflow:hidden;text-overflow:ellipsis'>${escapeHtml(s.name)}</div>"
        h += "<div style='font-size:24px;font-weight:bold'>${fmt(s.temp)}${u}</div>"
        h += "<div style='font-size:11px;opacity:.7'>${timeAgo(s.updated)}${tag ? ' &bull; ' + tag : ''}</div>"
        h += "</div>"
    }
    h += "</div>"
    h += "<div style='font-size:11px;opacity:.65;margin-top:6px'>As of ${new Date().format('h:mm:ss a', tz)}</div>"
    h += "</div>"
    return h
}

private String rangeBarHtml(BigDecimal avg) {
    if (avg == null || !(highOn() && highTemp != null && lowOn() && lowTemp != null)) return ""
    BigDecimal lo = lowTemp as BigDecimal, hi = highTemp as BigDecimal
    if (hi <= lo) return ""
    BigDecimal pad = (hi - lo) * 0.5
    BigDecimal min = lo - pad, max = hi + pad, span = max - min
    def pct = { BigDecimal v -> Math.max(0d, Math.min(100d, ((v - min) / span * 100) as double)) }
    double loP = pct(lo), hiP = pct(hi), aP = pct(avg)
    String s = "<div style='position:relative;height:14px;margin:14px 4px 4px;border-radius:7px;"
    s += "background:linear-gradient(to right,#1565c0 0%,#1565c0 ${loP}%,#43a047 ${loP}%,#43a047 ${hiP}%,#c62828 ${hiP}%,#c62828 100%)'>"
    s += "<div style='position:absolute;left:calc(${aP}% - 3px);top:-5px;width:6px;height:24px;background:currentColor;border-radius:3px'></div>"
    s += "</div>"
    return s
}

private String timeAgo(Date d) {
    if (!d) return "no update time"
    long secs = ((now() - d.time) / 1000L) as long
    if (secs < 60) return "just now"
    if (secs < 3600) return "${(secs / 60) as long} min ago"
    if (secs < 86400) return "${(secs / 3600) as long} hr ago"
    return "${(secs / 86400) as long} days ago"
}

private String readingsHtml(Map r) {
    String u = location.temperatureScale
    if (!r.all) return "<i>No readings.</i>"
    String rows = r.all.collect {
        "<tr><td>${escapeHtml(it.name)}</td><td style='text-align:right'>${fmt(it.temp)}°${u}</td><td>${it.stale ? '<span style=\"color:#c47a00\">stale – ignored</span>' : ''}</td></tr>"
    }.join("")
    return "<table style='border-collapse:collapse'>${rows}</table>"
}

private String sensorsSummary() {
    sensors ? "${sensors.size()} sensor(s) selected" : "Tap to choose sensors"
}

private String limitsSummary() {
    String u = "°${location.temperatureScale}"
    List p = []
    if (highOn() && highTemp != null) p << "High ${highTemp}${u}"
    if (lowOn() && lowTemp != null) p << "Low ${lowTemp}${u}"
    if (settings.singleLow != null) p << "Any sensor below ${settings.singleLow}${u}"
    p ? p.join(" / ") : "Tap to set limits and messages"
}

private String scheduleSummary() {
    List p = []
    if (startTime && endTime) {
        TimeZone tz = location.timeZone
        p << "${toDateTime(startTime).format('h:mm a', tz)}–${toDateTime(endTime).format('h:mm a', tz)}"
    } else p << "Any time"
    if (days) p << days.join(", ")
    if (modes) p << "Modes: ${modes.join(', ')}"
    if (delayMinutes) p << "Delay ${delayMinutes} min"
    int max = effectiveMax()
    if (max == 1) {
        p << "1 message per event"
    } else {
        String rp = (max == 0 ? "Unlimited messages" : "${max} messages") + ", every ${repeatMinutes ?: 30} min"
        if (durationMinutes) rp += " for up to ${durationMinutes} min"
        p << rp
    }
    if (dailyLimit) p << "Daily cap ${dailyLimit}"
    p.join(" • ")
}

private String notifySummary() {
    List p = []
    if (twilioEnabled) p << "Twilio SMS"
    if (notifyDevices) p << "${notifyDevices.size()} notification device(s)"
    p ? p.join(" + ") : "Tap to configure"
}

private String escapeHtml(String s) {
    s?.replace("&", "&amp;")?.replace("<", "&lt;")?.replace(">", "&gt;") ?: ""
}

/* ============================================================
 *  LOGGING
 * ============================================================ */

private void logDebug(String msg) { if (logEnable) log.debug "${app.label}: ${msg}" }
private void logInfo(String msg)  { if (txtEnable != false) log.info "${app.label}: ${msg}" }
