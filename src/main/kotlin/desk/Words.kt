package desk

import java.util.Locale

enum class Lang(val code: String, val title: String) {
    EN("en", "English"), RU("ru", "Русский"), SW("sw", "Kiswahili");

    val words: Words get() = when (this) { EN -> English; RU -> Russian; SW -> Swahili }
    val locale: Locale get() = Locale.forLanguageTag(code)

    companion object {
        /** The first language of the browser that the application speaks. */
        fun preferred(acceptLanguage: String?): Lang = acceptLanguage.orEmpty().split(",")
            .firstNotNullOfOrNull { wanted -> entries.find { wanted.trim().startsWith(it.code, ignoreCase = true) } } ?: EN
    }
}

/** Every phrase of the screens. A language that misses one does not compile. */
interface Words {
    val app: String
    val issueTab: String; val networkTab: String; val stockTab: String; val usageTab: String; val staffTab: String
    val signOut: String; val save: String; val language: String

    val signIn: String; val login: String; val password: String; val wrongPassword: String
    fun waitSeconds(n: Long): String

    val issueTitle: String; val room: String; val roomHint: String; val keyType: String; val cards: String; val issueAndPrint: String
    fun plan(plan: Plan): String
    fun term(plan: Plan): String
    fun ready(n: Int): String
    fun printed(n: Int): String
    val lastCard: String; val noCardsYet: String; val username: String; val timeStarts: String; val printAgain: String
    val badRoom: String; val notEnough: String
    val issuedKeys: String; val findRoom: String; val find: String; val issuedAt: String; val issuedBy: String; val state: String; val card: String; val noneForRoom: String
    fun stage(stage: Stage, left: String?): String
    val reserveCard: String

    val internetWorks: String; val internetDown: String; val internetUnknown: String
    fun since(time: String): String
    fun outages(count: Int, total: String, longest: String): String
    val noOutages: String
    fun duration(days: Long, hours: Int, minutes: Int): String
    val working: String; val outage: String; val noData: String
    fun pointsOnline(online: Int, all: Int): String
    fun devices(n: Int): String
    fun connected(n: Int): String
    val noContact: String; val checkPower: String; val nobodyHere: String
    val olderKey: String; val notSignedIn: String; fun roomNumber(room: String): String
    val strong: String; val good: String; val weak: String
    val routerSilent: String; val label: String; val forgetPoint: String

    val stockTitle: String; val stockHint: String; val keepAtLeast: String
    val createNow: String; val howMany: String; val createKeys: String
    val batches: String; val created: String; val readyColumn: String; val issuedColumn: String; val inUseColumn: String; val endedColumn: String
    val automatic: String; val makerStuck: String; val survives: String
    fun progress(done: Int, all: Int): String
    val olderKeys: String; fun olderKeysText(n: Int): String
    val reserve: String; val reserveText: String; val printReserve: String

    val usageTitle: String; val history: String
    fun usageAsOf(time: String): String
    fun usageLoading(date: String): String
    val today: String
    fun lastDays(n: Int): String
    fun keysUsed(n: Int): String
    val byDay: String; val guestTraffic: String; val otherTraffic: String; val byMonth: String; val month: String
    val downloaded: String; val uploaded: String; val keysColumn: String; val wholeLine: String; val mostUsed: String; val allTraffic: String
    val visitFrom: String; val visitTo: String; val visitLength: String
    fun usedInAll(volume: String): String
    /** Megabytes, gigabytes, terabytes. */
    val volumes: List<String>

    val staffTitle: String; val name: String; val administrator: String; val active: String; val turnOff: String; val turnOn: String
    val newPassword: String; val addPerson: String; val add: String; val loginTaken: String
    fun shortPassword(n: Int): String
    val mistake: String; val notAllowed: String; val back: String
}

private fun hm(hours: Int, minutes: Int, h: String, m: String) = listOfNotNull("$hours $h".takeIf { hours > 0 }, "$minutes $m".takeIf { minutes > 0 || hours == 0 }).joinToString(" ")

object English : Words {
    private fun n(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"
    override val app = "Hotel Wi-Fi"
    override val issueTab = "Issue a key"; override val networkTab = "Network"; override val stockTab = "Key stock"; override val usageTab = "Usage"; override val staffTab = "Staff"
    override val signOut = "Sign out"; override val save = "Save"; override val language = "Language"
    override val signIn = "Sign in"; override val login = "Login"; override val password = "Password"; override val wrongPassword = "The login or the password is wrong"
    override fun waitSeconds(n: Long) = "Too many attempts. Try again in $n s"
    override val issueTitle = "Issue a Wi-Fi key"; override val room = "Room"; override val roomHint = "Room number"; override val keyType = "Key type"; override val cards = "Cards"; override val issueAndPrint = "Issue and print"
    override fun plan(plan: Plan) = when (plan) { Plan.GUEST -> "Guest"; Plan.PRIORITY -> "Priority"; Plan.ONE_DAY -> "One day" }
    override fun term(plan: Plan) = if (plan.days == 1) "24 hours" else "${plan.days / 7} weeks"
    override fun ready(n: Int) = "$n ready"
    override fun printed(n: Int) = if (n == 1) "Card sent to the printer" else "$n cards sent to the printer"
    override val lastCard = "Last issued"; override val noCardsYet = "The card you issue appears here"; override val username = "Username"; override val timeStarts = "Time starts when the guest first signs in, not when the card is printed."; override val printAgain = "Print again"
    override val badRoom = "Enter a room: up to 12 letters and digits"; override val notEnough = "Not enough ready keys of this type. New ones are being created, try again in a minute."
    override val issuedKeys = "Issued keys"; override val findRoom = "Find a room"; override val find = "Find"; override val issuedAt = "Issued"; override val issuedBy = "By"; override val state = "State"; override val card = "Card"; override val noneForRoom = "No keys were issued to this room."
    override fun stage(stage: Stage, left: String?) = when (stage) { Stage.Planned -> "Being created"; Stage.Ready -> "Ready"; Stage.Issued -> "Waiting for first sign-in"; is Stage.InUse -> if (left == null) "In use" else "In use, $left left"; Stage.Ended -> "Ended" }
    override val reserveCard = "Reserve card"
    override val internetWorks = "Internet works"; override val internetDown = "Internet is down"; override val internetUnknown = "No data about the internet yet"
    override fun since(time: String) = "since $time"
    override fun outages(count: Int, total: String, longest: String) = "${n(count, "outage", "outages")} in 7 days, $total in total. The longest lasted $longest."
    override val noOutages = "No outages in 7 days."
    override fun duration(days: Long, hours: Int, minutes: Int) = if (days > 0) n(days.toInt(), "day", "days") else hm(hours, minutes, "h", "min")
    override val working = "Working"; override val outage = "Outage"; override val noData = "No data, the server had no power"
    override fun pointsOnline(online: Int, all: Int) = "$online of $all access points online"
    override fun devices(n: Int) = "${n(n, "device", "devices")} connected now"
    override fun connected(n: Int) = if (n == 0) "Works, empty" else "$n connected"
    override val noContact = "No contact"; override val checkPower = "Check that it has power."; override val nobodyHere = "Works, nobody is connected."
    override val olderKey = "Older key"; override val notSignedIn = "Not signed in"; override fun roomNumber(room: String) = "Room $room"
    override val strong = "Strong signal"; override val good = "Good signal"; override val weak = "Weak signal"
    override val routerSilent = "The router does not answer. What you see may be out of date."; override val label = "Name on this screen"; override val forgetPoint = "Remove from the list"
    override val stockTitle = "Keys ready to issue"; override val stockHint = "When a type falls below its minimum, a new batch is created by itself."; override val keepAtLeast = "Keep at least"
    override val createNow = "Create a batch now"; override val howMany = "How many"; override val createKeys = "Create keys"
    override val batches = "Batches"; override val created = "Created"; override val readyColumn = "Ready"; override val issuedColumn = "Issued"; override val inUseColumn = "In use"; override val endedColumn = "Ended"
    override val automatic = "automatically"; override val makerStuck = "The router does not accept new keys right now. The work will go on by itself."; override val survives = "After a power cut the work goes on from the same place."
    override fun progress(done: Int, all: Int) = "$done of $all created"
    override val olderKeys = "Older keys"; override fun olderKeysText(n: Int) = "${n(n, "unused key was", "unused keys were")} made before this application, and some are already with guests. They keep working, but the desk never offers them."
    override val reserve = "Paper reserve"; override val reserveText = "Eight printed Guest cards for the hours when the server has no power. Write the room on the card and enter it here later."; override val printReserve = "Print 8 reserve cards"
    override val usageTitle = "Internet use"; override val history = "Key history"
    override fun usageAsOf(time: String) = "Read from the router once an hour, last $time."
    override fun usageLoading(date: String) = "The router's past is still being read, done up to $date. The numbers keep growing until it is finished."
    override val today = "Today"; override fun lastDays(n: Int) = "Last $n days"; override fun keysUsed(n: Int) = "${n(n, "key", "keys")} used"
    override val byDay = "By day"; override val guestTraffic = "Guests with keys"; override val otherTraffic = "Everything else in the hotel"; override val byMonth = "By month"; override val month = "Month"
    override val downloaded = "Downloaded"; override val uploaded = "Uploaded"; override val keysColumn = "Keys"; override val wholeLine = "Whole hotel"; override val mostUsed = "Most used keys, 7 days"; override val allTraffic = "Total"
    override val visitFrom = "Signed in"; override val visitTo = "Last seen"; override val visitLength = "Time"; override fun usedInAll(volume: String) = "$volume in all"
    override val volumes = listOf("MB", "GB", "TB")
    override val staffTitle = "Staff"; override val name = "Name"; override val administrator = "Administrator"; override val active = "Has access"; override val turnOff = "Close access"; override val turnOn = "Open access"
    override val newPassword = "New password"; override val addPerson = "Add a person"; override val add = "Add"; override val loginTaken = "This login is taken"
    override fun shortPassword(n: Int) = "The password needs at least $n characters"
    override val mistake = "Something went wrong. Nothing was printed. Try again."; override val notAllowed = "Only an administrator can open this page."; override val back = "Back"
}

object Russian : Words {
    private fun n(n: Int, one: String, few: String, many: String) = "$n " + when {
        n % 10 == 1 && n % 100 != 11 -> one
        n % 10 in 2..4 && n % 100 !in 12..14 -> few
        else -> many
    }
    override val app = "Wi-Fi отеля"
    override val issueTab = "Выдать ключ"; override val networkTab = "Сеть"; override val stockTab = "Запас ключей"; override val usageTab = "Статистика"; override val staffTab = "Сотрудники"
    override val signOut = "Выйти"; override val save = "Сохранить"; override val language = "Язык"
    override val signIn = "Войти"; override val login = "Логин"; override val password = "Пароль"; override val wrongPassword = "Неверный логин или пароль"
    override fun waitSeconds(n: Long) = "Слишком много попыток. Повторите через $n с"
    override val issueTitle = "Выдать ключ Wi-Fi"; override val room = "Комната"; override val roomHint = "Номер комнаты"; override val keyType = "Тип ключа"; override val cards = "Карточек"; override val issueAndPrint = "Выдать и напечатать"
    override fun plan(plan: Plan) = when (plan) { Plan.GUEST -> "Гость"; Plan.PRIORITY -> "Быстрый"; Plan.ONE_DAY -> "На сутки" }
    override fun term(plan: Plan) = if (plan.days == 1) "24 часа" else "${plan.days / 7} недели"
    override fun ready(n: Int) = "готово: $n"
    override fun printed(n: Int) = if (n == 1) "Карточка отправлена на печать" else "Отправлено на печать: $n"
    override val lastCard = "Выдано последним"; override val noCardsYet = "Здесь появится выданная карточка"; override val username = "Имя"; override val timeStarts = "Срок начинается с первого входа гостя, а не с печати карточки."; override val printAgain = "Напечатать ещё раз"
    override val badRoom = "Введите комнату: до 12 букв и цифр"; override val notEnough = "Готовых ключей этого типа не хватает. Новые уже создаются, попробуйте через минуту."
    override val issuedKeys = "Выданные ключи"; override val findRoom = "Найти комнату"; override val find = "Найти"; override val issuedAt = "Выдан"; override val issuedBy = "Кто выдал"; override val state = "Состояние"; override val card = "Карточка"; override val noneForRoom = "Этой комнате ключи не выдавали."
    override fun stage(stage: Stage, left: String?) = when (stage) { Stage.Planned -> "Создаётся"; Stage.Ready -> "Готов"; Stage.Issued -> "Ждёт первого входа"; is Stage.InUse -> if (left == null) "Используется" else "Используется, осталось $left"; Stage.Ended -> "Закончился" }
    override val reserveCard = "Из резерва"
    override val internetWorks = "Интернет работает"; override val internetDown = "Интернета нет"; override val internetUnknown = "Об интернете пока нет данных"
    override fun since(time: String) = "с $time"
    override fun outages(count: Int, total: String, longest: String) = "За 7 дней ${n(count, "обрыв", "обрыва", "обрывов")}, всего $total. Самый долгий: $longest."
    override val noOutages = "За 7 дней обрывов не было."
    override fun duration(days: Long, hours: Int, minutes: Int) = if (days > 0) n(days.toInt(), "день", "дня", "дней") else hm(hours, minutes, "ч", "мин")
    override val working = "Работал"; override val outage = "Обрыв"; override val noData = "Нет данных, сервер был без питания"
    override fun pointsOnline(online: Int, all: Int) = "точек доступа на связи: $online из $all"
    override fun devices(n: Int) = "Сейчас подключено: ${n(n, "устройство", "устройства", "устройств")}"
    override fun connected(n: Int) = if (n == 0) "Работает, пусто" else "Подключено: $n"
    override val noContact = "Нет связи"; override val checkPower = "Проверьте, есть ли у неё питание."; override val nobodyHere = "Работает, никто не подключён."
    override val olderKey = "Старый ключ"; override val notSignedIn = "Вход не выполнен"; override fun roomNumber(room: String) = "Комната $room"
    override val strong = "Сильный сигнал"; override val good = "Хороший сигнал"; override val weak = "Слабый сигнал"
    override val routerSilent = "Маршрутизатор не отвечает. Данные на экране могли устареть."; override val label = "Название на этом экране"; override val forgetPoint = "Убрать из списка"
    override val stockTitle = "Ключи, готовые к выдаче"; override val stockHint = "Когда ключей какого-то типа меньше минимума, новая партия создаётся сама."; override val keepAtLeast = "Держать не меньше"
    override val createNow = "Создать партию сейчас"; override val howMany = "Сколько"; override val createKeys = "Создать ключи"
    override val batches = "Партии"; override val created = "Создана"; override val readyColumn = "Готовы"; override val issuedColumn = "Выданы"; override val inUseColumn = "Используются"; override val endedColumn = "Закончились"
    override val automatic = "автоматически"; override val makerStuck = "Маршрутизатор сейчас не принимает новые ключи. Работа продолжится сама."; override val survives = "После отключения питания работа продолжится с того же места."
    override fun progress(done: Int, all: Int) = "создано $done из $all"
    override val olderKeys = "Старые ключи"; override fun olderKeysText(n: Int) = "До появления этой программы сделано и не использовано: ${n(n, "ключ", "ключа", "ключей")}. Часть уже у гостей. Они работают, но стойка их не предлагает."
    override val reserve = "Бумажный резерв"; override val reserveText = "Восемь напечатанных карточек «Гость» на время, когда сервер без питания. Напишите комнату на карточке, а позже внесите её здесь."; override val printReserve = "Напечатать 8 карточек"
    override val usageTitle = "Использование интернета"; override val history = "История ключа"
    override fun usageAsOf(time: String) = "Данные читаются с маршрутизатора раз в час, последний раз: $time."
    override fun usageLoading(date: String) = "Прошлое ещё загружается с маршрутизатора, готово по $date. До конца загрузки числа будут расти."
    override val today = "Сегодня"; override fun lastDays(n: Int) = "За $n дней"; override fun keysUsed(n: Int) = "Использовано: ${n(n, "ключ", "ключа", "ключей")}"
    override val byDay = "По дням"; override val guestTraffic = "Гости с ключами"; override val otherTraffic = "Всё остальное в отеле"; override val byMonth = "По месяцам"; override val month = "Месяц"
    override val downloaded = "Получено"; override val uploaded = "Отправлено"; override val keysColumn = "Ключей"; override val wholeLine = "Весь отель"; override val mostUsed = "Больше всего за 7 дней"; override val allTraffic = "Всего"
    override val visitFrom = "Вход"; override val visitTo = "Был в сети до"; override val visitLength = "Время"; override fun usedInAll(volume: String) = "Всего $volume"
    override val volumes = listOf("МБ", "ГБ", "ТБ")
    override val staffTitle = "Сотрудники"; override val name = "Имя"; override val administrator = "Администратор"; override val active = "Есть доступ"; override val turnOff = "Закрыть доступ"; override val turnOn = "Открыть доступ"
    override val newPassword = "Новый пароль"; override val addPerson = "Добавить сотрудника"; override val add = "Добавить"; override val loginTaken = "Такой логин уже есть"
    override fun shortPassword(n: Int) = "В пароле должно быть не меньше $n знаков"
    override val mistake = "Что-то пошло не так. Ничего не напечатано. Попробуйте ещё раз."; override val notAllowed = "Эту страницу может открыть только администратор."; override val back = "Назад"
}

object Swahili : Words {
    override val app = "Wi-Fi ya hoteli"
    override val issueTab = "Toa ufunguo"; override val networkTab = "Mtandao"; override val stockTab = "Akiba ya funguo"; override val usageTab = "Matumizi"; override val staffTab = "Wafanyakazi"
    override val signOut = "Toka"; override val save = "Hifadhi"; override val language = "Lugha"
    override val signIn = "Ingia"; override val login = "Jina la kuingia"; override val password = "Nenosiri"; override val wrongPassword = "Jina la kuingia au nenosiri si sahihi"
    override fun waitSeconds(n: Long) = "Umejaribu mara nyingi. Jaribu tena baada ya sekunde $n"
    override val issueTitle = "Toa ufunguo wa Wi-Fi"; override val room = "Chumba"; override val roomHint = "Namba ya chumba"; override val keyType = "Aina ya ufunguo"; override val cards = "Kadi"; override val issueAndPrint = "Toa na uchapishe"
    override fun plan(plan: Plan) = when (plan) { Plan.GUEST -> "Mgeni"; Plan.PRIORITY -> "Kasi zaidi"; Plan.ONE_DAY -> "Siku moja" }
    override fun term(plan: Plan) = if (plan.days == 1) "Saa 24" else "Wiki ${plan.days / 7}"
    override fun ready(n: Int) = "Tayari: $n"
    override fun printed(n: Int) = if (n == 1) "Kadi imetumwa kwenye printa" else "Kadi $n zimetumwa kwenye printa"
    override val lastCard = "Iliyotolewa mwisho"; override val noCardsYet = "Kadi utakayotoa itaonekana hapa"; override val username = "Jina la mtumiaji"; override val timeStarts = "Muda unaanza mgeni anapoingia mara ya kwanza, si kadi inapochapishwa."; override val printAgain = "Chapisha tena"
    override val badRoom = "Andika chumba: herufi na tarakimu hadi 12"; override val notEnough = "Funguo za aina hii hazitoshi. Mpya zinatengenezwa, jaribu tena baada ya dakika moja."
    override val issuedKeys = "Funguo zilizotolewa"; override val findRoom = "Tafuta chumba"; override val find = "Tafuta"; override val issuedAt = "Ilitolewa"; override val issuedBy = "Aliyetoa"; override val state = "Hali"; override val card = "Kadi"; override val noneForRoom = "Chumba hiki hakijapewa ufunguo."
    override fun stage(stage: Stage, left: String?) = when (stage) { Stage.Planned -> "Inatengenezwa"; Stage.Ready -> "Tayari"; Stage.Issued -> "Inasubiri kutumika mara ya kwanza"; is Stage.InUse -> if (left == null) "Inatumika" else "Inatumika, imebaki $left"; Stage.Ended -> "Imeisha" }
    override val reserveCard = "Kadi ya akiba"
    override val internetWorks = "Intaneti inafanya kazi"; override val internetDown = "Hakuna intaneti"; override val internetUnknown = "Bado hakuna taarifa za intaneti"
    override fun since(time: String) = "tangu $time"
    override fun outages(count: Int, total: String, longest: String) = "Intaneti ilikatika mara $count kwa siku 7, jumla $total. Muda mrefu zaidi: $longest."
    override val noOutages = "Intaneti haijakatika kwa siku 7."
    override fun duration(days: Long, hours: Int, minutes: Int) = if (days > 0) "siku $days" else listOfNotNull("saa $hours".takeIf { hours > 0 }, "dakika $minutes".takeIf { minutes > 0 || hours == 0 }).joinToString(" ")
    override val working = "Ilifanya kazi"; override val outage = "Ilikatika"; override val noData = "Hakuna taarifa, seva haikuwa na umeme"
    override fun pointsOnline(online: Int, all: Int) = "vituo vya Wi-Fi vinavyofanya kazi: $online kati ya $all"
    override fun devices(n: Int) = "Vifaa vilivyounganishwa sasa: $n"
    override fun connected(n: Int) = if (n == 0) "Kinafanya kazi, hakuna mtu" else "Vifaa: $n"
    override val noContact = "Hakuna mawasiliano"; override val checkPower = "Angalia kama kina umeme."; override val nobodyHere = "Kinafanya kazi, hakuna aliyeunganishwa."
    override val olderKey = "Ufunguo wa zamani"; override val notSignedIn = "Hajaingia"; override fun roomNumber(room: String) = "Chumba $room"
    override val strong = "Mawimbi yenye nguvu"; override val good = "Mawimbi mazuri"; override val weak = "Mawimbi dhaifu"
    override val routerSilent = "Ruta haijibu. Taarifa hizi zinaweza kuwa za zamani."; override val label = "Jina kwenye skrini hii"; override val forgetPoint = "Ondoa kwenye orodha"
    override val stockTitle = "Funguo zilizo tayari kutolewa"; override val stockHint = "Aina ikipungua chini ya kiwango, funguo mpya hutengenezwa zenyewe."; override val keepAtLeast = "Zisipungue"
    override val createNow = "Tengeneza funguo sasa"; override val howMany = "Ngapi"; override val createKeys = "Tengeneza funguo"
    override val batches = "Mafungu"; override val created = "Lilitengenezwa"; override val readyColumn = "Tayari"; override val issuedColumn = "Zimetolewa"; override val inUseColumn = "Zinatumika"; override val endedColumn = "Zimeisha"
    override val automatic = "yenyewe"; override val makerStuck = "Ruta haipokei funguo mpya kwa sasa. Kazi itaendelea yenyewe."; override val survives = "Umeme ukikatika, kazi itaendelea kutoka ilipoishia."
    override fun progress(done: Int, all: Int) = "zimetengenezwa $done kati ya $all"
    override val olderKeys = "Funguo za zamani"; override fun olderKeysText(n: Int) = "Funguo $n ambazo hazijatumika zilitengenezwa kabla ya programu hii, na baadhi wageni wanazo. Bado zinafanya kazi, lakini hazitolewi hapa."
    override val reserve = "Kadi za akiba"; override val reserveText = "Kadi nane za Mgeni kwa saa ambazo seva haina umeme. Andika chumba kwenye kadi, kisha kiingize hapa baadaye."; override val printReserve = "Chapisha kadi 8 za akiba"
    override val usageTitle = "Matumizi ya intaneti"; override val history = "Historia ya ufunguo"
    override fun usageAsOf(time: String) = "Taarifa husomwa kutoka kwenye ruta kila saa, mara ya mwisho: $time."
    override fun usageLoading(date: String) = "Taarifa za zamani bado zinasomwa kutoka kwenye ruta, hadi $date. Namba zitaongezeka hadi kazi iishe."
    override val today = "Leo"; override fun lastDays(n: Int) = "Siku $n zilizopita"; override fun keysUsed(n: Int) = "Funguo zilizotumika: $n"
    override val byDay = "Kwa siku"; override val guestTraffic = "Wageni wenye funguo"; override val otherTraffic = "Matumizi mengine ya hoteli"; override val byMonth = "Kwa mwezi"; override val month = "Mwezi"
    override val downloaded = "Zilizopokelewa"; override val uploaded = "Zilizotumwa"; override val keysColumn = "Funguo"; override val wholeLine = "Hoteli nzima"; override val mostUsed = "Funguo zilizotumika zaidi, siku 7"; override val allTraffic = "Jumla"
    override val visitFrom = "Aliingia"; override val visitTo = "Alionekana mwisho"; override val visitLength = "Muda"; override fun usedInAll(volume: String) = "Jumla $volume"
    override val volumes = listOf("MB", "GB", "TB")
    override val staffTitle = "Wafanyakazi"; override val name = "Jina"; override val administrator = "Msimamizi"; override val active = "Ana ruhusa"; override val turnOff = "Funga ruhusa"; override val turnOn = "Fungua ruhusa"
    override val newPassword = "Nenosiri jipya"; override val addPerson = "Ongeza mfanyakazi"; override val add = "Ongeza"; override val loginTaken = "Jina hili la kuingia tayari lipo"
    override fun shortPassword(n: Int) = "Nenosiri liwe na angalau herufi $n"
    override val mistake = "Kuna hitilafu. Hakuna kilichochapishwa. Jaribu tena."; override val notAllowed = "Msimamizi pekee anaweza kufungua ukurasa huu."; override val back = "Rudi"
}
