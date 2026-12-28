package desk

import kotlinx.html.*
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class Tab(val path: String, val forAdmin: Boolean = false) { ISSUE("/"), NETWORK("/network"), STOCK("/stock"), USAGE("/usage", forAdmin = true), STAFF("/staff", forAdmin = true) }

/** Everything a page needs to speak to one person: who it is, which language, what time it is in the hotel. */
class Reader(val staff: Staff, private val zone: ZoneId, val now: Instant, val network: NetworkSummary) {
    val words = staff.lang.words
    private val clock = DateTimeFormatter.ofPattern("HH:mm", staff.lang.locale)
    private val full = DateTimeFormatter.ofPattern("d MMM, HH:mm", staff.lang.locale)
    private val fullWithYear = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", staff.lang.locale)
    private val date = DateTimeFormatter.ofPattern("EEE d", staff.lang.locale)
    private val short = DateTimeFormatter.ofPattern("d MMM", staff.lang.locale)
    private val long = DateTimeFormatter.ofPattern("d MMM yyyy", staff.lang.locale)
    private val month = DateTimeFormatter.ofPattern("LLLL yyyy", staff.lang.locale)
    val today: LocalDate get() = now.atZone(zone).toLocalDate()

    fun time(at: Instant): String = at.atZone(zone).let { if (it.toLocalDate() == now.atZone(zone).toLocalDate()) it.format(clock) else it.format(full) }
    fun full(at: Instant): String = at.atZone(zone).let { it.format(if (it.year == today.year) full else fullWithYear) }
    fun day(strip: DayStrip): String = strip.day.format(date)
    fun short(day: LocalDate): String = day.format(short)
    fun date(at: Instant): String = at.atZone(zone).format(long)
    fun month(month: YearMonth): String = month.format(this.month).replaceFirstChar { it.titlecase(staff.lang.locale) }

    /** Decimal units, as internet providers count. */
    fun volume(bytes: Long): String {
        val step = words.volumes.indices.last { it == 0 || bytes >= Math.powExact(1000L, it + 2) }
        val number = bytes / Math.powExact(1000L, step + 2).toDouble()
        return "%.${if (step == 0 || number >= 100) 0 else 1}f\u00a0%s".format(staff.lang.locale, number, words.volumes[step])
    }
    fun span(d: Duration): String = words.duration(d.toDays(), d.toHoursPart(), d.toMinutesPart())
    fun stage(voucher: Voucher): String {
        val stage = voucher.stage(now)
        return words.stage(stage, (stage as? Stage.InUse)?.until?.let { span(Duration.between(now, it)) })
    }
}

data class NetworkSummary(val online: Boolean?, val pointsOnline: Int, val points: Int)

private fun HEAD.common(title: String) {
    title(title)
    meta("viewport", "width=device-width, initial-scale=1")
    link("/static/desk.css", "stylesheet")
    link("/static/icon.svg", "icon", "image/svg+xml")
    script(src = "/static/desk.js") { defer = true }
}

fun HTML.page(r: Reader, tab: Tab, title: String, refresh: Boolean = false, content: MAIN.() -> Unit) {
    val w = r.words
    lang = r.staff.lang.code
    head {
        common("$title · ${w.app}")
        if (refresh) meta(content = "30") { httpEquiv = "refresh" }
    }
    body {
        header {
            strong { +w.app }
            nav {
                for (t in Tab.entries) {
                    if (t.forAdmin && !r.staff.admin) continue
                    a(t.path) {
                        if (t == tab) attributes["aria-current"] = "page"
                        +when (t) { Tab.ISSUE -> w.issueTab; Tab.NETWORK -> w.networkTab; Tab.STOCK -> w.stockTab; Tab.USAGE -> w.usageTab; Tab.STAFF -> w.staffTab }
                    }
                }
            }
            a("/network", classes = "summary") { +"${internet(w, r.network.online)}, ${w.pointsOnline(r.network.pointsOnline, r.network.points)}" }
            form("/lang", method = FormMethod.post, classes = "langs") {
                attributes["aria-label"] = w.language
                hiddenInput(name = "back") { value = tab.path }
                for (l in Lang.entries) button(type = ButtonType.submit, name = "lang") {
                    value = l.name
                    attributes["lang"] = l.code
                    attributes["title"] = l.title
                    attributes["aria-pressed"] = "${l == r.staff.lang}"
                    +l.code.uppercase()
                }
            }
            form("/logout", method = FormMethod.post) { button { +"${r.staff.name}: ${w.signOut}" } }
        }
        main { content() }
    }
}

private fun internet(w: Words, online: Boolean?) = when (online) { true -> w.internetWorks; false -> w.internetDown; null -> w.internetUnknown }

fun HTML.loginPage(lang: Lang, problem: String?) {
    val w = lang.words
    this.lang = lang.code
    head { common(w.signIn) }
    body("login") {
        main {
            h1 { +w.app }
            form("/login", method = FormMethod.post) {
                field(w.login, "login") { textInput(name = "login") { id = "login"; required = true; autoFocus = true; attributes["autocomplete"] = "username"; attributes["autocapitalize"] = "none" } }
                field(w.password, "password") { passwordInput(name = "password") { id = "password"; required = true; attributes["autocomplete"] = "current-password" } }
                problem(problem)
                button(classes = "go") { +w.signIn }
            }
        }
    }
}

fun HTML.messagePage(lang: Lang, text: (Words) -> String) {
    this.lang = lang.code
    head { common(lang.words.app) }
    body("login") { main { h1 { +lang.words.app }; p { +text(lang.words) }; p { a("/") { +lang.words.back } } } }
}

class IssueView(val stock: List<Stock>, val fresh: List<Voucher>, val print: Boolean, val issued: List<Voucher>, val histories: Map<String, Long>, val room: String?, val problem: String?)

fun HTML.issuePage(r: Reader, v: IssueView) = page(r, Tab.ISSUE, r.words.issueTitle) {
    val w = r.words
    div("columns") {
        section {
            h1 { +w.issueTitle }
            form("/issue", method = FormMethod.post) {
                field(w.roomHint, "room") { textInput(name = "room") { id = "room"; classes = setOf("big"); required = true; maxLength = "12"; autoFocus = true; attributes["autocomplete"] = "off" } }
                problem(v.problem)
                fieldSet("choice") {
                    legend { +w.keyType }
                    for (s in v.stock) label {
                        radioInput(name = "plan") { value = s.plan.name; checked = s.plan == Plan.GUEST }
                        span("title") { +w.plan(s.plan) }
                        span { +"${w.term(s.plan)}, ${s.plan.mbps}\u00a0Mbit/s" }
                        span("quiet") { +w.ready(s.ready) }
                    }
                }
                div("row") {
                    field(w.cards, "count") { stepper("count", 1, 1, Vouchers.MAX_CARDS) }
                    button(classes = "go") { +w.issueAndPrint }
                }
            }
        }
        section("panel") {
            h2 { +(if (v.fresh.isEmpty()) w.noCardsYet else if (v.print) w.printed(v.fresh.size) else w.lastCard) }
            for (k in v.fresh) article("key") {
                p { strong { +roomOf(w, k) }; span { +"${w.plan(k.plan)}, ${w.term(k.plan)}" } }
                dl {
                    dt { +w.username }; dd { +k.username }
                    dt { +w.password }; dd { +k.password?.reveal().orEmpty() }
                }
            }
            p { +w.timeStarts }
            if (v.print) iframe(classes = "printer") { src = "/print?ids=${v.fresh.joinToString(",") { "${it.id}" }}"; title = w.card }
        }
    }
    section {
        div("row between") {
            h2 { +w.issuedKeys }
            form("/", method = FormMethod.get, classes = "row") {
                label { htmlFor = "find"; +w.findRoom }
                searchInput(name = "room") { id = "find"; value = v.room.orEmpty(); maxLength = "12" }
                button { +w.find }
            }
        }
        if (v.issued.isEmpty() && v.room != null) p { +w.noneForRoom }
        else dataTable(w.room, w.username, w.keyType, w.issuedAt, w.issuedBy, w.state, w.card) {
            for (k in v.issued) tr {
                if (k.room != null) th(scope = ThScope.row) { +k.room }
                else td {
                    form("/voucher/room", method = FormMethod.post, classes = "row") {
                        hiddenInput(name = "id") { value = "${k.id}" }
                        textInput(name = "room") { attributes["aria-label"] = "${w.reserveCard}: ${w.roomHint}"; placeholder = w.reserveCard; required = true; maxLength = "12" }
                        button { +w.save }
                    }
                }
                td { v.histories[k.username]?.let { a(historyOf(it)) { +k.username } } ?: +k.username }
                td { +w.plan(k.plan) }
                td { +r.time(k.issuedAt!!) }
                td { +k.issuedBy.orEmpty() }
                td { +r.stage(k) }
                td { if (k.password != null && k.stage(r.now) != Stage.Ended) a("/?fresh=${k.id}&print=1") { +w.printAgain } }
            }
        }
    }
}

private fun roomOf(w: Words, k: Voucher) = k.room?.let(w::roomNumber) ?: w.reserveCard

/** Cards for one or more A4 sheets, eight on each. Always in English: guests read it, not the desk. */
fun HTML.printPage(keys: List<Voucher>, guests: GuestNetwork) {
    lang = "en"
    head { common("Wi-Fi") }
    body("sheet") {
        for (k in keys) article {
            header { h1 { +"Karibu! Your Wi-Fi" }; strong { +(k.room?.let { "Room $it" } ?: "Room ______") } }
            p { b { +"1. " }; +"Join the network "; b { +guests.name }; +", password "; b { +guests.password.reveal() } }
            p { b { +"2. " }; +"On the page that opens, sign in with" }
            dl {
                dt { +"Username" }; dd { +k.username }
                dt { +"Password" }; dd { +k.password!!.reveal() }
            }
            p { b { +"Up to ${k.devices}\u00a0devices at once" }; +", for ${English.term(k.plan)} after your first sign-in." }
            p { +"No sign-in page? Open "; b { +guests.signInPage }; +" in your browser." }
        }
    }
}

class NetworkPageView(val last: Span?, val spans: List<Span>, val strips: List<DayStrip>, val points: List<Point>, val seen: Seen?, val rooms: Map<String, String?>, val chosen: String?)

fun HTML.networkPage(r: Reader, v: NetworkPageView) = page(r, Tab.NETWORK, r.words.networkTab, refresh = true) {
    val w = r.words
    if (v.seen == null || Duration.between(v.seen.at, r.now) > Point.PATIENCE) p("alarm") { +w.routerSilent }
    div("columns wide") {
        section {
            h1 { +internet(w, r.network.online) }
            if (r.network.online != null) p("lead") { +w.since(r.time(v.last!!.from)) }
            val outages = v.spans.filterNot(Span::online)
            p { +(if (outages.isEmpty()) w.noOutages else w.outages(outages.size, r.span(outages.fold(Duration.ZERO) { sum, o -> sum + o.length }), r.span(outages.maxOf(Span::length)))) }
        }
        section("days") {
            for (strip in v.strips) div {
                span { +r.day(strip) }
                strip(r, strip)
            }
            div("hours") { for (h in listOf("00:00", "06:00", "12:00", "18:00", "24:00")) span { +h } }
            p("legend") {
                span("online") { +w.working }; span("outage") { +w.outage }; span("no-data") { +w.noData }
            }
        }
    }
    val devices = v.seen?.view?.devices.orEmpty().groupBy(Device::point)
    section {
        h2 { +w.devices(devices.values.sumOf(List<Device>::size)) }
        div("columns wide points") {
            ul {
                for (p in v.points) li {
                    val lost = p.lostAt(r.now)
                    a("/network?point=${p.identity.urlEncoded()}", classes = if (lost) "lost" else null) {
                        if (p.identity == v.chosen) attributes["aria-current"] = "true"
                        strong { +p.label }
                        span { +(if (lost) w.noContact else w.connected(devices[p.identity].orEmpty().size)) }
                    }
                }
            }
            v.points.find { it.identity == v.chosen }?.let { p ->
                section("panel") {
                    h2 { +p.label }
                    val here = devices[p.identity].orEmpty()
                    when {
                        p.lostAt(r.now) -> p { strong { +"${w.noContact} ${w.since(r.time(p.seenAt))}. " }; +w.checkPower }
                        here.isEmpty() -> p { +w.nobodyHere }
                    }
                    for (d in here.sortedBy(Device::since)) article("device") {
                        div {
                            strong { +who(w, d, v.rooms) }
                            d.hostName?.let { span { +it } }
                        }
                        div {
                            d.signal?.let { span { +(if (it >= -60) w.strong else if (it >= -72) w.good else w.weak) } }
                            span("quiet") { +w.since(r.time(d.since)) }
                        }
                    }
                    if (r.staff.admin) {
                        form("/points/rename", method = FormMethod.post, classes = "row") {
                            hiddenInput(name = "identity") { value = p.identity }
                            field(w.label, "label") { textInput(name = "label") { id = "label"; value = p.label; required = true; maxLength = "40" } }
                            button { +w.save }
                        }
                        if (p.lostAt(r.now)) form("/points/forget", method = FormMethod.post) {
                            hiddenInput(name = "identity") { value = p.identity }
                            button { +w.forgetPoint }
                        }
                    }
                }
            }
        }
    }
}

private fun who(w: Words, d: Device, rooms: Map<String, String?>) = when {
    d.knownAs != null -> d.knownAs
    d.username == null -> w.notSignedIn
    d.username in rooms -> rooms[d.username]?.let(w::roomNumber) ?: w.reserveCard
    else -> w.olderKey
}

/** One day as a drawing; the unit is a second, so nothing has to be rounded. */
private fun FlowContent.strip(r: Reader, strip: DayStrip) {
    val start = strip.pieces.first().from
    fun seconds(d: Duration) = d.toSeconds()
    val shapes = strip.pieces.filter { it.mark != Mark.FUTURE }.joinToString("") { p ->
        """<rect class="${p.mark.name.lowercase().replace('_', '-')}" x="${seconds(Duration.between(start, p.from))}" width="${seconds(Duration.between(p.from, p.until))}" height="1"/>"""
    }
    val outages = strip.pieces.filter { it.mark == Mark.OUTAGE }
    div("strip") {
        attributes["role"] = "img"
        attributes["aria-label"] = if (outages.isEmpty()) r.words.working else outages.joinToString { "${r.words.outage} ${r.time(it.from)}, ${r.span(Duration.between(it.from, it.until))}" }
        unsafe { +"""<svg viewBox="0 0 ${seconds(strip.length)} 1" preserveAspectRatio="none" aria-hidden="true">$shapes</svg>""" }
    }
}

class StockView(val stock: List<Stock>, val batches: List<Batch>, val foreign: Int?, val stuck: Boolean)

fun HTML.stockPage(r: Reader, v: StockView) = page(r, Tab.STOCK, r.words.stockTab, refresh = v.batches.any { !it.finished }) {
    val w = r.words
    section {
        h1 { +w.stockTitle }
        p("lead") { +w.stockHint }
        if (v.stuck) p("alarm") { +w.makerStuck }
        div("tiles") {
            for (s in v.stock) article("panel") {
                h2 { +w.plan(s.plan) }
                p("figure") { +"${s.ready}" }
                form("/stock/minimum", method = FormMethod.post, classes = "row") {
                    hiddenInput(name = "plan") { value = s.plan.name }
                    label { htmlFor = "min-${s.plan}"; +w.keepAtLeast }
                    numberInput(name = "minimum") { id = "min-${s.plan}"; min = "0"; max = "${Vouchers.MAX_BATCH / 2}"; value = "${s.minimum}"; required = true }
                    button { +w.save }
                }
            }
        }
    }
    div("columns") {
        section {
            h2 { +w.createNow }
            form("/stock/batch", method = FormMethod.post) {
                fieldSet("choice") {
                    legend { +w.keyType }
                    for (plan in Plan.entries) label { radioInput(name = "plan") { value = plan.name; checked = plan == Plan.GUEST }; span("title") { +w.plan(plan) } }
                }
                div("row") {
                    field(w.howMany, "count") { numberInput(name = "count") { id = "count"; min = "1"; max = "${Vouchers.MAX_BATCH}"; value = "50"; required = true } }
                    button(classes = "go") { +w.createKeys }
                }
            }
        }
        section {
            h2 { +w.reserve }
            p { +w.reserveText }
            form("/stock/reserve", method = FormMethod.post) { button { +w.printReserve } }
            v.foreign?.takeIf { it > 0 }?.let { h2 { +w.olderKeys }; p { +w.olderKeysText(it) } }
        }
    }
    section {
        h2 { +w.batches }
        dataTable(w.keyType, w.created, w.issuedBy, w.readyColumn, w.issuedColumn, w.inUseColumn, w.endedColumn) {
            for (b in v.batches) tr {
                th(scope = ThScope.row) {
                    +w.plan(b.plan)
                    if (!b.finished) { progress { max = "${b.size}"; value = "${b.onRouter}" }; span("quiet") { +w.progress(b.onRouter, b.size) } }
                }
                td { +r.full(b.createdAt) }
                td { +(b.createdBy ?: w.automatic) }
                for (n in listOf(b.ready, b.issued, b.inUse, b.ended)) td { +"$n" }
            }
        }
        p("quiet") { +w.survives }
    }
}

class UsageView(val readUntil: Instant?, val days: List<UsedDay>, val periods: List<Period>, val months: List<UsedMonth>, val most: List<UsedKey>, val rooms: Map<String, String?>) {
    /** [length] in days, today included. */
    class Period(val length: Int, val guests: Traffic, val keys: Int)
}

private fun historyOf(key: Long) = "/history?key=$key"

fun HTML.usagePage(r: Reader, v: UsageView) = page(r, Tab.USAGE, r.words.usageTitle) {
    val w = r.words
    section {
        h1 { +w.usageTitle }
        p("lead") {
            when {
                v.readUntil == null -> +w.usageLoading("…")
                Duration.between(v.readUntil, r.now) > Watch.USAGE_STEP -> +w.usageLoading(r.date(v.readUntil))
                else -> +w.usageAsOf(r.time(v.readUntil))
            }
        }
        div("tiles") {
            for (p in v.periods) article("panel") {
                h2 { +(if (p.length == 1) w.today else w.lastDays(p.length)) }
                p("figure volume") { +r.volume(p.guests.total) }
                p { +w.guestTraffic }
                p { +w.keysUsed(p.keys) }
            }
        }
    }
    section {
        h2 { +w.byDay }
        bars(r, v.days)
        p("legend") { span { +w.guestTraffic }; if (v.days.any { it.line != null }) span("rest") { +w.otherTraffic } }
    }
    section {
        h2 { +w.mostUsed }
        dataTable(w.username, w.room, w.allTraffic, w.downloaded, w.uploaded) {
            for (k in v.most) tr {
                th(scope = ThScope.row) { a(historyOf(k.id)) { +k.username } }
                td { +(if (k.username in v.rooms) v.rooms[k.username] ?: w.reserveCard else w.olderKey) }
                for (n in listOf(k.traffic.total, k.traffic.down, k.traffic.up)) td { +r.volume(n) }
            }
        }
    }
    section {
        h2 { +w.byMonth }
        dataTable(w.month, w.guestTraffic, w.downloaded, w.uploaded, w.keysColumn, w.wholeLine) {
            for (m in v.months) tr {
                th(scope = ThScope.row) { +r.month(m.month) }
                for (n in listOf(m.guests.total, m.guests.down, m.guests.up)) td { +r.volume(n) }
                td { +"${m.keys}" }
                td { +(m.line?.let { r.volume(it.total) } ?: "—") }
            }
        }
    }
}

/** A column for a day: guests below, the rest of the hotel above them. The height is a share of the highest day. */
private fun FlowContent.bars(r: Reader, days: List<UsedDay>) {
    fun whole(d: UsedDay) = maxOf(d.guests.total, d.line?.total ?: 0)
    val highest = days.maxOf(::whole).coerceAtLeast(1)
    val shapes = days.withIndex().joinToString("") { (x, d) ->
        fun column(kind: String, amount: Long) = (amount * 1000.0 / highest).toInt().let { """<rect class="$kind" x="${x * 10 + 1}" width="8" y="${1000 - it}" height="$it"/>""" }
        val said = listOfNotNull(r.short(d.day), "${r.words.guestTraffic}: ${r.volume(d.guests.total)}", r.words.keysUsed(d.keys), d.line?.let { "${r.words.wholeLine}: ${r.volume(it.total)}" })
        """<g><title>${said.joinToString("\n")}</title><rect class="hit" x="${x * 10}" width="10" height="1000"/>${column("rest", whole(d))}${column("guests", d.guests.total)}</g>"""
    }
    div("bars") {
        attributes["role"] = "img"
        attributes["aria-label"] = days.joinToString { "${r.short(it.day)}: ${r.volume(it.guests.total)}" }
        span("quiet") { +r.volume(highest) }
        unsafe { +"""<svg viewBox="0 0 ${days.size * 10} 1000" preserveAspectRatio="none">$shapes</svg>""" }
        div { for (d in listOf(days.first(), days[days.size / 2], days.last())) span { +r.short(d.day) } }
    }
}

class HistoryView(val key: UsedKey, val voucher: Voucher?, val visits: List<Visit>)

fun HTML.historyPage(r: Reader, v: HistoryView) = page(r, Tab.ISSUE, r.words.history) {
    val w = r.words
    section {
        h1 { +"${w.history} ${v.key.username}" }
        p("lead") {
            +(v.voucher?.let { "${roomOf(w, it)}, ${w.plan(it.plan)}. ${w.issuedAt}: ${r.time(it.issuedAt!!)}, ${it.issuedBy.orEmpty()}. ${r.stage(it)}." } ?: "${w.olderKey}.")
        }
        p { strong { +w.usedInAll(r.volume(v.key.traffic.total)) } }
        dataTable(w.visitFrom, w.visitTo, w.visitLength, w.downloaded, w.uploaded) {
            for (visit in v.visits) tr {
                th(scope = ThScope.row) { +r.full(visit.from) }
                td { +r.full(visit.last) }
                td { +r.span(Duration.between(visit.from, visit.last)) }
                td { +r.volume(visit.traffic.down) }
                td { +r.volume(visit.traffic.up) }
            }
        }
    }
}

fun HTML.staffPage(r: Reader, all: List<Staff>, problem: String?) = page(r, Tab.STAFF, r.words.staffTitle) {
    val w = r.words
    section {
        h1 { +w.staffTitle }
        problem(problem)
        dataTable(w.name, w.login, w.state, w.newPassword) {
            for (s in all) tr {
                th(scope = ThScope.row) { +s.name; if (s.admin) span("quiet") { +" ${w.administrator}" } }
                td { +s.login }
                td {
                    if (s.id == r.staff.id) +w.active
                    else form("/staff/access", method = FormMethod.post) {
                        hiddenInput(name = "id") { value = "${s.id}" }
                        hiddenInput(name = "active") { value = "${!s.active}" }
                        button { +(if (s.active) w.turnOff else w.turnOn) }
                    }
                }
                td {
                    form("/staff/password", method = FormMethod.post, classes = "row") {
                        hiddenInput(name = "id") { value = "${s.id}" }
                        passwordInput(name = "password") { attributes["aria-label"] = "${w.newPassword}: ${s.name}"; newPassword() }
                        button { +w.save }
                    }
                }
            }
        }
    }
    section {
        h2 { +w.addPerson }
        form("/staff/add", method = FormMethod.post, classes = "row") {
            field(w.name, "name") { textInput(name = "name") { id = "name"; required = true; maxLength = "60" } }
            field(w.login, "login") { textInput(name = "login") { id = "login"; required = true; maxLength = "40"; attributes["autocomplete"] = "off"; attributes["autocapitalize"] = "none" } }
            field(w.password, "password") { passwordInput(name = "password") { id = "password"; newPassword() } }
            label("check") { checkBoxInput(name = "admin"); +w.administrator }
            button(classes = "go") { +w.add }
        }
    }
}

private fun INPUT.newPassword() {
    required = true
    minLength = "${StaffRoom.SHORTEST_PASSWORD}"
    attributes["autocomplete"] = "new-password"
}

private fun FlowContent.field(title: String, id: String, input: DIV.() -> Unit) = div("field") { label { htmlFor = id; +title }; input() }
private fun FlowContent.problem(text: String?) { if (text != null) p("problem") { attributes["role"] = "alert"; +text } }

private fun FlowContent.stepper(name: String, start: Int, least: Int, most: Int) = div("stepper") {
    button(type = ButtonType.button) { attributes["data-step"] = "-1"; attributes["aria-label"] = "−1"; +"−" }
    numberInput(name = name) { id = name; min = "$least"; max = "$most"; value = "$start"; required = true }
    button(type = ButtonType.button) { attributes["data-step"] = "1"; attributes["aria-label"] = "+1"; +"+" }
}

private fun FlowContent.dataTable(vararg columns: String, rows: TBODY.() -> Unit) = div("scroll") {
    table {
        thead { tr { for (c in columns) th(scope = ThScope.col) { +c } } }
        tbody { rows() }
    }
}
