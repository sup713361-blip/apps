package dev.reader.watch

/** Одно соединение с часами на весь процесс: им пользуются и экран приложения, и служба чата. */
object Connection {
    @Volatile
    var link: WatchLink? = null

    /** Экран приложения открыт: если закрыт и служба остановилась, соединение можно закрыть. */
    @Volatile
    var activityAlive = false
}
