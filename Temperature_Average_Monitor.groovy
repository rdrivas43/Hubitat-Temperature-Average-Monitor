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

String appVersion() { return "1.3.0" }
String appVersionDate() { return "2026-12-19" }

definition(
    name: "Temperature Average Monitor",
    namespace: "rdrcode",
    author: "RDR",
    description: "Averages selected temperature sensors and sends Twilio SMS / push alerts when the average is out of range.",
    category: "Convenience",
    iconUrl: "",
    iconX2Url: "",
    iconX3Url: "",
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
        if (sensors) {
            section() {
                paragraph displayHtml()
                input "btnRefresh", "button", title: "Refresh"
            }
        }
        section() {
            label title: "Name this monitor", required: true, defaultValue: "Temperature Monitor"
        }
        section("<b>Alert status</b>") {
            paragraph statusHtml()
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
                  defaultValue: 0, range: "0..10080"
            input "minSensors", "number", title: "Minimum valid sensors required to evaluate",
                  defaultValue: 1, range: "1..100"
            input "decimals", "enum", title: "Decimal places", options: ["0", "1", "2"], defaultValue: "1"
            input "createChild", "bool", title: "Create a virtual device that shows the average temperature",
                  defaultValue: false
            input "offlineAlert", "bool", title: "Alert when too few sensors are reporting (and when they're back)",
                  defaultValue: true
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
            if (highEnabled) input "highTemp", "decimal", title: "High limit (${u})", required: true
            input "lowEnabled", "bool", title: "Alert when average is BELOW a limit", defaultValue: true, submitOnChange: true
            if (lowEnabled) input "lowTemp", "decimal", title: "Low limit (${u})", required: true
            input "hysteresis", "decimal", title: "Hysteresis (${u}) – how far back inside the limit before it counts as normal",
                  defaultValue: 1.0, range: "0..20"
            limitWarnings().each { paragraph "<span style='color:#c62828'><b>Check:</b> ${it}</span>" }
        }
        section("<b>Alert message</b>") {
            input "alertMessage", "textarea", title: "Out-of-range message", required: true, submitOnChange: true,
                  defaultValue: "ALERT %label%: Average temp is %avg%°%unit% - %status% (limit %limit%°%unit%). %devices%"
            input "recoveryEnabled", "bool", title: "Send a message when the average returns to normal",
                  defaultValue: true, submitOnChange: true
            if (recoveryEnabled) {
                input "recoveryMessage", "textarea", title: "Back-to-normal message", submitOnChange: true,
                      defaultValue: "%label%: Average temp back to normal at %avg%°%unit% (out of range %duration% min)."
            }
            paragraph placeholderHelp()
        }
        if (sensors && alertMessage) {
            section("<b>Preview (using current readings)</b>") {
                def r = getReadings()
                String cond = (highEnabled ? "high" : (lowEnabled ? "low" : "normal"))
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
                paragraph "<span style='color:#c62828'><b>Check:</b> set both a From and an Until time – one alone is ignored.</span>"
            }
        }
        section("<b>Before the first alert</b>") {
            input "delayMinutes", "number", title: "Average must stay out of range this many minutes before alerting (0 = immediately)",
                  defaultValue: 0, range: "0..1440"
        }
        section("<b>How many messages</b>") {
            input "maxAlerts", "number", title: "Messages to send per event, including the first (1 = just one, 0 = keep sending until back to normal)",
                  defaultValue: 3, range: "0..1000", required: true, submitOnChange: true
            input "dailyLimit", "number", title: "Daily cap – most alert messages this monitor may send per day, across all events (0 = no cap)",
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
                twilioWarnings().each { paragraph "<span style='color:#c62828'><b>Check:</b> ${it}</span>" }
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
                paragraph "<small>" + state.smsResults.collect { k, v -> "${escapeHtml(k)}: ${escapeHtml(v)}" }.join("<br>") + "</small>"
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
    unschedule()
    initialize()
}

def uninstalled() {
    getChildDevices().each { deleteChildDevice(it.deviceNetworkId) }
}

def initialize() {
    logInfo "Initializing v${appVersion()}"
    state.version = appVersion()
    if (!state.condition) resetEvent()
    state.fastPoll = false
    if (sensors) subscribe(sensors, "temperature", tempHandler)
    manageChild()
    if ((state.condition ?: "normal") != "normal") startFastPoll()   // keep repeats on time after a settings save mid-alert
    runEvery5Minutes("evaluate")      // catches stale sensors & window changes
    if (logEnable) runIn(1800, "logsOff")
    evaluate()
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
        String msg = "TEST - " + buildMessage(tpl, cond == "normal" ? (highEnabled ? "high" : "low") : cond, r)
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

    int needed = (minSensors ?: 1) as int
    if (r.avg == null || r.valid.size() < needed) {
        logDebug "Not enough valid sensors (${r.valid.size()}/${needed}); skipping evaluation"
        if (!state.sensorsDown) {
            state.sensorsDown = true
            log.warn "${app.label}: only ${r.valid.size()} of ${needed} required sensors reporting"
            if (offlineAlert != false) sendAll("${app.label}: only ${r.valid.size()} of ${needed} required temperature sensors are reporting. Monitoring paused.")
        }
        return
    }
    if (state.sensorsDown) {
        state.sensorsDown = false
        logInfo "Enough sensors reporting again"
        if (offlineAlert != false) sendAll("${app.label}: sensors reporting again. Average ${fmt(r.avg)} ${location.temperatureScale}.")
    }
    state.lastAvg = r.avg.toString()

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

private String determineCondition(BigDecimal avg, boolean useHysteresis) {
    BigDecimal h = useHysteresis ? ((hysteresis ?: 0) as BigDecimal) : 0G
    String cur = state.condition ?: "normal"
    BigDecimal hi = (highEnabled && highTemp != null) ? (highTemp as BigDecimal) : null
    BigDecimal lo = (lowEnabled && lowTemp != null) ? (lowTemp as BigDecimal) : null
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
        return
    }

    int count = (state.alertCount ?: 0) as int
    if (dailyCapReached()) {
        logDebug "Daily cap of ${dailyLimit} reached; alert held"
        return
    }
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
    String key = todayKey()
    state.dayCount = (state.dayKey == key ? ((state.dayCount ?: 0) as int) : 0) + 1
    state.dayKey = key
    logInfo "Sending alert #${state.alertCount}: ${msg}"
    sendAll(msg)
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

// Messages per event. Falls back to the old "repeat" toggle for monitors set up before this option existed.
private int effectiveMax() {
    if (settings.maxAlerts != null) return settings.maxAlerts as int
    return (settings.repeatEnabled == false) ? 1 : 0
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
    unschedule("periodicCheck")
    state.fastPoll = false
}

private boolean inWindow() {
    TimeZone tz = location.timeZone
    Date nowDate = new Date()
    if (days && !(nowDate.format("EEEE", tz) in days)) return false
    if (modes && !(location.mode in modes)) return false
    if (startTime && endTime) {
        return timeOfDayIsBetween(toDateTime(startTime), toDateTime(endTime), nowDate, tz)
    }
    return true
}

/* ============================================================
 *  READINGS
 * ============================================================ */

private Map getReadings() {
    List all = []
    long staleMs = ((staleMinutes ?: 0) as long) * 60000L
    sensors?.each { d ->
        def t = d.currentValue("temperature")
        if (t == null) return
        // Many drivers skip events when the value doesn't change, so a steady sensor's last temperature
        // event can be hours old. Use the device's last activity (any report) for staleness instead.
        Date seen = null
        try { seen = d.getLastActivity() } catch (e) { }
        if (!seen) seen = d.currentState("temperature")?.date
        boolean stale = staleMs > 0 && seen && (now() - seen.time) > staleMs
        all << [name: d.displayName, temp: (t as BigDecimal), stale: stale, updated: seen]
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

    return msg.length() > 1600 ? msg.substring(0, 1597) + "..." : msg
}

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
    notifyDevices?.each { it.deviceNotification(msg) }
    if (twilioEnabled) {
        sendTwilio(smsPlain != false ? smsText(msg) : msg)
    } else if (notifyDevices) {
        state.lastSendResult = "Sent to notification devices at ${new Date().format('MMM d h:mm a', location.timeZone)}"
    } else {
        state.lastSendResult = "No notification method configured"
        log.warn "${app.label}: no notification method configured"
    }
}

private void sendTwilio(String msg) {
    if (!twilioSid || !twilioToken || !twilioFrom || !twilioTo) {
        log.warn "${app.label}: Twilio settings incomplete"
        state.lastSendResult = "Twilio settings incomplete"
        return
    }
    String sid = twilioSid.trim()
    String from = twilioFrom.trim()
    String user = twilioKeySid?.trim() ?: sid      // API Key SID if provided, else Account SID
    String auth = "${user}:${twilioToken.trim()}".bytes.encodeBase64().toString()
    String fromParam = from.startsWith("MG") ? "MessagingServiceSid" : "From"

    twilioTo.split(",")*.trim().findAll { it }.each { String to ->
        String body = "To=${enc(to)}&${fromParam}=${enc(from)}&Body=${enc(msg)}"
        Map params = [
            uri               : "https://api.twilio.com/2010-04-01/Accounts/${sid}/Messages.json",
            headers           : [Authorization: "Basic ${auth}"],
            requestContentType: "application/x-www-form-urlencoded",
            contentType       : "application/json",
            body              : body,
            timeout           : 20
        ]
        logDebug "Twilio -> ${mask(to)}"
        asynchttpPost("twilioResponse", params, [to: to, msg: msg])
    }
}

def twilioResponse(resp, data) {
    String stamp = new Date().format("MMM d h:mm a", location.timeZone)
    String to = mask(data?.to)
    Map results = (state.smsResults ?: [:]) as Map
    if (resp.status in [200, 201]) {
        logInfo "SMS sent to ${to}"
        results[to] = "sent ${stamp}"
        state.lastSendResult = "SMS sent at ${stamp}"
    } else {
        String err = ""
        try { err = resp.getErrorData() } catch (e) { err = resp.status.toString() }
        log.error "${app.label}: Twilio error ${resp.status} sending to ${to}: ${err}"
        results[to] = "FAILED ${stamp} (HTTP ${resp.status})"
        state.lastSendResult = "Twilio error ${resp.status} to ${to} at ${stamp}: ${err}"
        // Make sure a failed text doesn't go unnoticed
        notifyDevices?.each { it.deviceNotification("${app.label}: SMS to ${to} failed (HTTP ${resp.status}). Message: ${data?.msg}") }
    }
    state.smsResults = results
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

private List limitWarnings() {
    List w = []
    if (highEnabled && lowEnabled && highTemp != null && lowTemp != null && (highTemp as BigDecimal) <= (lowTemp as BigDecimal)) {
        w << "the high limit must be above the low limit."
    }
    if (highEnabled && lowEnabled && highTemp != null && lowTemp != null && hysteresis &&
        (hysteresis as BigDecimal) >= ((highTemp as BigDecimal) - (lowTemp as BigDecimal))) {
        w << "hysteresis is as large as the gap between the limits; use a smaller value."
    }
    if (!highEnabled && !lowEnabled) w << "no limits are turned on, so no alerts will be sent."
    return w
}

private List twilioWarnings() {
    List w = []
    if (twilioSid && !(twilioSid.trim() ==~ /AC[0-9a-fA-F]{32}/)) w << "Account SID should be AC followed by 32 characters."
    if (twilioKeySid && !(twilioKeySid.trim() ==~ /SK[0-9a-fA-F]{32}/)) w << "API Key SID should be SK followed by 32 characters."
    if (twilioFrom && !(twilioFrom.trim() ==~ /\+[1-9]\d{6,14}/ || twilioFrom.trim() ==~ /MG[0-9a-fA-F]{32}/)) {
        w << "From should be a number like +15551234567 or a Messaging Service SID (MG...)."
    }
    twilioTo?.split(",")*.trim()?.findAll { it }?.each { n ->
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

private String statusHtml() {
    if (!sensors) return "<i>No sensors selected yet.</i>"
    Map r = getReadings()
    String u = location.temperatureScale
    String cond = state.condition ?: "normal"
    String color = cond == "normal" ? "green" : "red"
    TimeZone tz = location.timeZone
    String s = "<b>Average:</b> ${fmt(r.avg)}°${u} &nbsp; <b>Status:</b> <span style='color:${color}'>${statusWord(cond)}</span>"
    s += "<br><b>Alert window open now:</b> ${inWindow() ? 'Yes' : 'No'}"
    if (state.sensorsDown) s += "<br><span style='color:#c62828'><b>Too few sensors reporting – monitoring paused</b></span>"
    (limitWarnings() + (twilioEnabled ? twilioWarnings() : [])).each { s += "<br><span style='color:#c62828'><b>Check:</b> ${it}</span>" }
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

private String displayHtml() {
    Map r = getReadings()
    String u = "°${location.temperatureScale}"
    String cond = state.condition ?: "normal"
    Map colors = [normal: "#2e7d32", high: "#c62828", low: "#1565c0"]
    String c = colors[cond] ?: "#2e7d32"
    TimeZone tz = location.timeZone

    String avgTxt = r.avg != null ? "${fmt(r.avg)}${u}" : "--"
    List limits = []
    if (lowEnabled && lowTemp != null) limits << "Low limit ${fmt(lowTemp as BigDecimal)}${u}"
    if (highEnabled && highTemp != null) limits << "High limit ${fmt(highTemp as BigDecimal)}${u}"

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
        String border = "#ccc"
        String tag = ""
        if (s.stale) { border = "#f9a825"; tag = "stale – ignored" }
        else if (r.valid.size() > 1 && s.name == r.hottest?.name) { border = "#c62828"; tag = "warmest" }
        else if (r.valid.size() > 1 && s.name == r.coldest?.name) { border = "#1565c0"; tag = "coldest" }
        h += "<div style='flex:1 1 140px;border:2px solid ${border};border-radius:10px;padding:8px 10px'>"
        h += "<div style='font-size:12px;color:#555;white-space:nowrap;overflow:hidden;text-overflow:ellipsis'>${escapeHtml(s.name)}</div>"
        h += "<div style='font-size:24px;font-weight:bold'>${fmt(s.temp)}${u}</div>"
        h += "<div style='font-size:11px;color:#777'>${timeAgo(s.updated)}${tag ? ' &bull; ' + tag : ''}</div>"
        h += "</div>"
    }
    h += "</div>"
    h += "<div style='font-size:11px;color:#888;margin-top:6px'>As of ${new Date().format('h:mm:ss a', tz)}</div>"
    h += "</div>"
    return h
}

private String rangeBarHtml(BigDecimal avg) {
    if (avg == null || !(highEnabled && highTemp != null && lowEnabled && lowTemp != null)) return ""
    BigDecimal lo = lowTemp as BigDecimal, hi = highTemp as BigDecimal
    if (hi <= lo) return ""
    BigDecimal pad = (hi - lo) * 0.5
    BigDecimal min = lo - pad, max = hi + pad, span = max - min
    def pct = { BigDecimal v -> Math.max(0d, Math.min(100d, ((v - min) / span * 100) as double)) }
    double loP = pct(lo), hiP = pct(hi), aP = pct(avg)
    String s = "<div style='position:relative;height:14px;margin:14px 4px 4px;border-radius:7px;"
    s += "background:linear-gradient(to right,#1565c0 0%,#1565c0 ${loP}%,#43a047 ${loP}%,#43a047 ${hiP}%,#c62828 ${hiP}%,#c62828 100%)'>"
    s += "<div style='position:absolute;left:calc(${aP}% - 3px);top:-5px;width:6px;height:24px;background:#222;border-radius:3px'></div>"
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
        "<tr><td>${escapeHtml(it.name)}</td><td style='text-align:right'>${fmt(it.temp)}°${u}</td><td>${it.stale ? '<span style=\"color:orange\">stale – ignored</span>' : ''}</td></tr>"
    }.join("")
    return "<table style='border-collapse:collapse'>${rows}</table>"
}

private String sensorsSummary() {
    sensors ? "${sensors.size()} sensor(s) selected" : "Tap to choose sensors"
}

private String limitsSummary() {
    String u = "°${location.temperatureScale}"
    List p = []
    if (highEnabled && highTemp != null) p << "High ${highTemp}${u}"
    if (lowEnabled && lowTemp != null) p << "Low ${lowTemp}${u}"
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
