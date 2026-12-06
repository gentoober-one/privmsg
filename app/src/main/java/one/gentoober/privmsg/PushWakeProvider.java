package one.gentoober.privmsg;

/** Optional wake-up source. It receives no message or relationship identifiers. */
interface PushWakeProvider {
    void register(Runnable wake);
    PushWakeProvider NONE = wake -> { };
}
