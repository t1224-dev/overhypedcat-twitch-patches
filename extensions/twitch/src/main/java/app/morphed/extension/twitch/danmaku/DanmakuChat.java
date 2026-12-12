package app.morphed.extension.twitch.danmaku;

import android.util.Log;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

import app.morphed.extension.twitch.App;
import app.morphed.extension.twitch.Included;
import app.morphed.extension.twitch.patches.DebugLog;
import app.morphed.extension.twitch.patches.Watching;
import app.morphed.extension.twitch.settings.PatchSettings;

/**
 * Reads the watched channel's live chat over Twitch IRC, anonymously, for the danmaku overlay.
 *
 * <p>The app's own chat is not hooked: its row binder runs again whenever a row is recycled, so
 * flowing from there would repeat old messages on every scroll. A second, read-only IRC connection
 * sees each message once, in order, and keeps working when Twitch renames its chat classes (the
 * channel name comes from the player's playlist request, which the other patches already read).
 * The cost is one small socket while a live stream is watched with danmaku on.
 */
public final class DanmakuChat {
    public interface Listener {
        void onMessage(TwitchIrc.Message message);

        /** A message was deleted, a user timed out (login), or the chat cleared (both null). */
        void onClear(String messageId, String login);
    }

    private static final String HOST = "irc.chat.twitch.tv";
    private static final int PORT = 6697; // IRC over TLS
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final long RECONNECT_MIN_MS = 1_000;
    private static final long RECONNECT_MAX_MS = 30_000;

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Object LOCK = new Object();
    private static String wantedChannel;
    private static Thread thread;
    private static SSLSocket socket;
    private static volatile String status = "";

    private DanmakuChat() {
    }

    public static void addListener(Listener listener) {
        LISTENERS.addIfAbsent(listener);
    }

    public static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }

    /** A few words for the switch's status line: the channel, or why nothing flows. */
    public static String status() {
        return status;
    }

    /**
     * Called on the overlay's tick while a player is on screen. Starts, switches or stops the
     * connection to match the switch, the watched channel, and whether the stream is still
     * being watched (its playlist requests stop when the player closes or pauses for long).
     */
    public static void sync() {
        try {
            String channel = null;
            if (Included.danmakuChat() && PatchSettings.danmakuChat() && Watching.active()) {
                channel = TwitchIrc.channelName(PatchSettings.watchingChannel());
            }
            synchronized (LOCK) {
                if (channel == null ? wantedChannel == null : channel.equals(wantedChannel)) return;
                wantedChannel = channel;
                closeSocketLocked();
                if (channel != null && (thread == null || !thread.isAlive())) {
                    thread = new Thread(DanmakuChat::run, "TwitchMorphed-danmaku");
                    thread.setDaemon(true);
                    thread.start();
                }
                status = channel == null ? "" : "Joining #" + channel + "…";
            }
        } catch (Throwable t) {
            Log.e(App.TAG, "Danmaku chat sync failed", t);
        }
    }

    /** Stops reading (the screen went away); the next sync starts again if still wanted. */
    public static void stop() {
        try {
            synchronized (LOCK) {
                wantedChannel = null;
                status = "";
                closeSocketLocked();
            }
        } catch (Throwable t) {
            Log.e(App.TAG, "Danmaku chat stop failed", t);
            DebugLog.log("PROBLEM Danmaku chat stop: " + t);
        }
    }

    private static void closeSocketLocked() {
        SSLSocket open = socket;
        socket = null;
        if (open != null) {
            try {
                open.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String wanted() {
        synchronized (LOCK) {
            return wantedChannel;
        }
    }

    private static void run() {
        long backoff = RECONNECT_MIN_MS;
        try {
            while (true) {
                String channel = wanted();
                if (channel == null) return;
                try {
                    read(channel);
                    backoff = RECONNECT_MIN_MS;
                } catch (Throwable t) {
                    if (channel.equals(wanted())) {
                        status = "Chat connection lost, retrying…";
                        DebugLog.log("Danmaku: chat connection to #" + channel + " failed: " + t);
                    }
                }
                if (wanted() == null) return;
                // A channel switch closes the socket, which lands here: rejoin at once, no backoff.
                if (!channel.equals(wanted())) continue;
                try {
                    Thread.sleep(backoff);
                } catch (InterruptedException e) {
                    return;
                }
                backoff = Math.min(RECONNECT_MAX_MS, backoff * 2);
            }
        } catch (Throwable t) {
            // Never let an unexpected Throwable escape this background thread and crash Twitch.
            Log.e(App.TAG, "Danmaku chat loop failed", t);
            DebugLog.log("PROBLEM Danmaku chat loop: " + Log.getStackTraceString(t));
            status = "";
        }
    }

    private static void read(String channel) throws Exception {
        SSLSocket connection = (SSLSocket) SSLSocketFactory.getDefault().createSocket();
        synchronized (LOCK) {
            if (!channel.equals(wantedChannel)) {
                connection.close();
                return;
            }
            socket = connection;
        }
        try {
            connection.connect(new InetSocketAddress(HOST, PORT), CONNECT_TIMEOUT_MS);
            connection.startHandshake();
            BufferedWriter out = new BufferedWriter(new OutputStreamWriter(
                    connection.getOutputStream(), StandardCharsets.UTF_8));
            BufferedReader in = new BufferedReader(new InputStreamReader(
                    connection.getInputStream(), StandardCharsets.UTF_8));
            // Anonymous read-only login: any justinfan nick, the well-known dummy password.
            send(out, "CAP REQ :twitch.tv/tags twitch.tv/commands");
            send(out, "PASS SCHMOOPIIE");
            send(out, "NICK justinfan" + (10000 + new Random().nextInt(89999)));
            send(out, "JOIN #" + channel);
            status = "Flowing #" + channel;
            DebugLog.log("Danmaku: joined #" + channel);
            String line;
            while ((line = in.readLine()) != null) {
                if (!channel.equals(wanted())) return;
                TwitchIrc.Event event = TwitchIrc.parse(line, channel);
                switch (event.kind) {
                    case PING:
                        send(out, "PONG :tmi.twitch.tv");
                        break;
                    case RECONNECT:
                        return; // the run loop rejoins
                    case MESSAGE:
                        for (Listener listener : LISTENERS) {
                            try {
                                listener.onMessage(event.message);
                            } catch (Throwable t) {
                                Log.e(App.TAG, "A danmaku listener failed", t);
                            }
                        }
                        break;
                    case DELETE_MESSAGE:
                        clear(event.target, null);
                        break;
                    case CLEAR_USER:
                        clear(null, event.target);
                        break;
                    default:
                        break;
                }
            }
        } finally {
            synchronized (LOCK) {
                if (socket == connection) socket = null;
            }
            try {
                connection.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void clear(String messageId, String login) {
        for (Listener listener : LISTENERS) {
            try {
                listener.onClear(messageId, login);
            } catch (Throwable t) {
                Log.e(App.TAG, "A danmaku listener failed", t);
            }
        }
    }

    private static void send(BufferedWriter out, String line) throws Exception {
        out.write(line);
        out.write("\r\n");
        out.flush();
    }
}
