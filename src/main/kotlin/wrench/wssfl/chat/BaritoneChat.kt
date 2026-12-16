package wrench.wssfl.chat

/**
 * Runs `#` lines as Baritone commands, and lists them for the chat suggestions.
 *
 * Baritone listens to the vanilla chat screen and to the vanilla chat packet, and this chat uses
 * neither of them. So a `#` line goes straight to Baritone's own chat control through its public
 * API, the same control a typed line in the vanilla chat reaches.
 *
 * The API is reached with reflection: the add-on builds and runs without Baritone installed, and
 * nothing is loaded until the first `#` line.
 */
object BaritoneChat {

    /** The prefix Baritone uses by default; its own settings still decide what it accepts. */
    const val PREFIX = "#"

    private var send: ((String) -> Boolean)? = null
    private var commandNames: List<String>? = null
    private var loaded = false
    private var namesLoaded = false

    /** Baritone's command manager, and the method that completes the arguments of a line. */
    private var manager: Any? = null
    private var managerLoaded = false
    private var complete: java.lang.reflect.Method? = null
    private var completeLoaded = false

    /**
     * Hands a `#` line to Baritone.
     *
     * Returns true when Baritone took the line, so it must not go to the server. Returns false when
     * the line is not a Baritone line, or Baritone is not installed.
     */
    fun handle(text: String): Boolean {
        if (!text.startsWith(PREFIX)) {
            return false
        }

        val call = load() ?: return false
        return runCatching { call(text) }.getOrDefault(false)
    }

    /**
     * The commands that start with what is typed after `#`, written as full `#name` lines.
     *
     * A line that already has a space is a command with arguments, and no command completes those.
     * A bare `#` reads the names again, so a command that Baritone added after the last look shows up.
     */
    fun suggestions(typed: String): List<String> {
        // After a space the line has arguments, and Baritone completes those itself: block names
        // after `#goto `, setting names after `#set `, and so on.
        if (typed.any { it.isWhitespace() }) {
            return arguments(typed)
        }

        val line = PREFIX + typed
        val all = names(refresh = typed.isEmpty()) ?: return emptyList()

        return all.filter { it.startsWith(line, ignoreCase = true) && it.length > line.length }
    }

    /**
     * What Baritone offers next for a line that already has a command, such as the blocks that
     * `#goto ` can take. The names come back as typed, so the caller puts one where the word is.
     */
    private fun arguments(typed: String): List<String> {
        val manager = manager() ?: return emptyList()

        val method = synchronized(this) {
            if (!completeLoaded) {
                completeLoaded = true
                complete = runCatching {
                    Class.forName("baritone.api.command.manager.ICommandManager")
                        .getMethod("tabComplete", String::class.java)
                }.getOrNull()
            }

            complete
        } ?: return emptyList()

        val stream = runCatching { method.invoke(manager, typed) as? java.util.stream.Stream<*> }
            .getOrNull() ?: return emptyList()

        return runCatching {
            stream.iterator().asSequence().mapNotNull { it as? String }.distinct().toList()
        }.getOrDefault(emptyList())
    }

    /** Finds the Baritone API once; the result stays null when Baritone is not installed. */
    private fun load(): ((String) -> Boolean)? {
        synchronized(this) {
            if (loaded) {
                return send
            }

            loaded = true
            send = runCatching {
                val baritone = baritone() ?: return@runCatching null
                val chatEvent = Class.forName("baritone.api.event.events.ChatEvent")
                val handler = Class.forName("baritone.api.IBaritone")
                    .getMethod("getGameEventHandler")
                    .invoke(baritone) ?: return@runCatching null
                val onSendChat = Class.forName("baritone.api.event.IGameEventHandler")
                    .getMethod("onSendChatMessage", chatEvent)
                val isCancelled = chatEvent.getMethod("isCancelled")
                val createEvent = chatEvent.getConstructor(String::class.java)

                val call: (String) -> Boolean = { line ->
                    val event = createEvent.newInstance(line)
                    onSendChat.invoke(handler, event)
                    isCancelled.invoke(event) as Boolean
                }

                call
            }.getOrNull()

            return send
        }
    }

    /**
     * Every name Baritone takes after `#`: its commands, and the settings it treats as commands.
     *
     * @param refresh Read the names again, used when the list is opened with a bare `#`.
     */
    private fun names(refresh: Boolean): List<String>? {
        synchronized(this) {
            if (namesLoaded && !refresh) {
                return commandNames
            }

            val read = readNames()

            if (read != null) {
                commandNames = read
                namesLoaded = true
            }

            return commandNames
        }
    }

    /** Reads the names the way Baritone's own tab completion builds them, then tidies them. */
    private fun readNames(): List<String>? {
        val manager = manager() ?: return null

        // TabCompleteHelper is Baritone's own list: the commands, then every setting it accepts
        // as a command. A setting such as `#allowBreak` is a real line Baritone runs, so the list
        // must have it as well as the commands.
        val fromHelper = runCatching {
            val helperClass = Class.forName("baritone.api.command.helpers.TabCompleteHelper")
            val helper = helperClass.getConstructor().newInstance()
            helperClass
                .getMethod("addCommands", Class.forName("baritone.api.command.manager.ICommandManager"))
                .invoke(helper, manager)
            helperClass.getMethod("addSettings").invoke(helper)

            (helperClass.getMethod("stream").invoke(helper) as? java.util.stream.Stream<*>)
                ?.iterator()
                ?.asSequence()
                ?.mapNotNull { it as? String }
                ?.toList()
        }.getOrNull()

        val names = fromHelper?.takeIf { it.isNotEmpty() } ?: registryNames(manager) ?: return null

        return names.mapNotNull { name ->
            name.takeIf { it.isNotBlank() }?.let { PREFIX + it }
        }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    /** The command names alone, for a Baritone too old to hand out its tab completion list. */
    private fun registryNames(manager: Any): List<String>? = runCatching {
        val registry = Class.forName("baritone.api.command.manager.ICommandManager")
            .getMethod("getRegistry")
            .invoke(manager) ?: return@runCatching null
        val entries = entries(registry).orEmpty()
        val getNames = Class.forName("baritone.api.command.ICommand").getMethod("getNames")

        entries.flatMap { command ->
            val names = runCatching { getNames.invoke(command) as? List<*> }
                .getOrNull()
                .orEmpty()

            names.mapNotNull { it as? String }
        }
    }.getOrNull()

    /** Baritone's command manager, found once; null while Baritone is not installed. */
    private fun manager(): Any? {
        synchronized(this) {
            if (managerLoaded) {
                return manager
            }

            managerLoaded = true
            manager = runCatching {
                val baritone = baritone() ?: return@runCatching null
                Class.forName("baritone.api.IBaritone")
                    .getMethod("getCommandManager")
                    .invoke(baritone)
            }.getOrNull()

            return manager
        }
    }

    private fun baritone(): Any? = runCatching {
        val provider = Class.forName("baritone.api.BaritoneAPI")
            .getMethod("getProvider")
            .invoke(null)

        Class.forName("baritone.api.IBaritoneProvider")
            .getMethod("getPrimaryBaritone")
            .invoke(provider)
    }.getOrNull()

    /** The registry holds its commands in a public `entries` collection, not a plain list. */
    private fun entries(registry: Any): List<*>? {
        val field = runCatching { registry.javaClass.getField("entries") }.getOrElse {
            runCatching {
                registry.javaClass.getDeclaredField("entries").apply { isAccessible = true }
            }.getOrNull()
        } ?: return null

        return runCatching { (field.get(registry) as? Iterable<*>)?.toList() }.getOrNull()
    }
}
