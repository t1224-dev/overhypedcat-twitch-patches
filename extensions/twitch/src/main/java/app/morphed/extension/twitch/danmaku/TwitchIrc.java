package app.morphed.extension.twitch.danmaku;

import java.util.HashMap;
import java.util.Map;

/**
 * The bits of Twitch's IRC chat the danmaku overlay needs, parsed without Android so they can be
 * unit tested. Chat is read anonymously (a {@code justinfan} nick, no account, no token), the same
 * way desktop danmaku extensions read it; nothing is ever sent but PONG.
 */
public final class TwitchIrc {
    private TwitchIrc() {
    }

    /** One chat message: who sent it, what it says, and the id a later CLEARMSG names it by. */
    public static final class Message {
        public final String id;
        public final String login;
        public final String displayName;
        public final String text;
        /** The sender's chosen name color (0xRRGGBB), or -1 when they have none. */
        public final int color;
        /** Numeric Twitch room-id from PRIVMSG tags, or null if absent. */
        public final String roomId;

        Message(String id, String login, String displayName, String text, int color) {
            this(id, login, displayName, text, color, null);
        }

        Message(String id, String login, String displayName, String text, int color, String roomId) {
            this.id = id;
            this.login = login;
            this.displayName = displayName;
            this.text = text;
            this.color = color;
            this.roomId = roomId;
        }
    }

    /** What a line asks the overlay to do; most lines ask for nothing. */
    public static final class Event {
        public enum Kind { NONE, MESSAGE, DELETE_MESSAGE, CLEAR_USER, PING, RECONNECT, ROOM_STATE }

        public final Kind kind;
        public final Message message;
        /** For DELETE_MESSAGE the message id, for CLEAR_USER the login, for ROOM_STATE the room-id. */
        public final String target;

        private Event(Kind kind, Message message, String target) {
            this.kind = kind;
            this.message = message;
            this.target = target;
        }

        static Event none() {
            return new Event(Kind.NONE, null, null);
        }
    }

    /**
     * Parses one IRC line. Only {@code channel}'s messages count: a connection is joined to one
     * room, but a line for another room (left over from a switch) must not flow over this stream.
     */
    public static Event parse(String line, String channel) {
        if (line == null || channel == null) return Event.none();
        // Not trim(): it would eat a /me action's trailing \u0001 marker.
        String rest = line.replaceAll("^[ \\t]+|[ \\t\\r\\n]+$", "");
        if (rest.isEmpty()) return Event.none();
        if (rest.startsWith("PING")) return new Event(Event.Kind.PING, null, null);
        if (rest.startsWith("RECONNECT")) return new Event(Event.Kind.RECONNECT, null, null);

        Map<String, String> tags = new HashMap<>();
        if (rest.startsWith("@")) {
            int space = rest.indexOf(' ');
            if (space < 0) return Event.none();
            for (String tag : rest.substring(1, space).split(";")) {
                int equals = tag.indexOf('=');
                if (equals > 0) tags.put(tag.substring(0, equals), unescape(tag.substring(equals + 1)));
                else if (!tag.isEmpty()) tags.put(tag, "");
            }
            rest = ltrim(rest.substring(space + 1));
        }

        String login = null;
        if (rest.startsWith(":")) {
            int space = rest.indexOf(' ');
            if (space < 0) return Event.none();
            String prefix = rest.substring(1, space);
            int bang = prefix.indexOf('!');
            login = bang > 0 ? prefix.substring(0, bang) : prefix;
            rest = ltrim(rest.substring(space + 1));
        }

        int space = rest.indexOf(' ');
        String command = space < 0 ? rest : rest.substring(0, space);
        String params = space < 0 ? "" : ltrim(rest.substring(space + 1));
        String trailing = null;
        int colon = params.indexOf(" :");
        if (colon >= 0) {
            trailing = params.substring(colon + 2);
            params = params.substring(0, colon).trim();
        } else if (params.startsWith(":")) {
            trailing = params.substring(1);
            params = "";
        }
        // Server lines carry a prefix (":tmi.twitch.tv RECONNECT") and no room.
        if (command.equals("PING")) return new Event(Event.Kind.PING, null, null);
        if (command.equals("RECONNECT")) return new Event(Event.Kind.RECONNECT, null, null);
        String room = params.startsWith("#") ? params.substring(1) : params;
        if (!channel.equalsIgnoreCase(room)) return Event.none();

        switch (command) {
            case "PRIVMSG": {
                if (trailing == null || trailing.trim().isEmpty()) return Event.none();
                // A /me action arrives wrapped in \u0001ACTION ... \u0001; flow the words alone.
                // Checked before trimming: trim would eat the \u0001 markers themselves.
                String text = trailing;
                if (text.startsWith("\u0001ACTION ") && text.endsWith("\u0001")) {
                    text = text.substring(8, text.length() - 1);
                }
                text = text.trim();
                if (text.isEmpty()) return Event.none();
                String displayName = tags.get("display-name");
                if (displayName == null || displayName.isEmpty()) displayName = login;
                return new Event(Event.Kind.MESSAGE,
                        new Message(tags.get("id"), login, displayName, text,
                                color(tags.get("color")), validRoomId(tags.get("room-id"))),
                        null);
            }
            case "ROOMSTATE": {
                String roomId = validRoomId(tags.get("room-id"));
                return roomId == null ? Event.none()
                        : new Event(Event.Kind.ROOM_STATE, null, roomId);
            }
            case "CLEARMSG": {
                String id = tags.get("target-msg-id");
                return id == null ? Event.none()
                        : new Event(Event.Kind.DELETE_MESSAGE, null, id);
            }
            case "CLEARCHAT": {
                // With a trailing login it is a timeout/ban of that user; without, the whole
                // chat was cleared, which the overlay answers by clearing every comment.
                return new Event(Event.Kind.CLEAR_USER, null,
                        trailing == null || trailing.trim().isEmpty() ? null : trailing.trim());
            }
            default:
                return Event.none();
        }
    }

    /** Leading spaces off, trailing left alone: trim() would eat a /me action's marker. */
    private static String ltrim(String value) {
        int i = 0;
        while (i < value.length() && (value.charAt(i) == ' ' || value.charAt(i) == '\t')) i++;
        return value.substring(i);
    }

    /** IRCv3 tag escapes: \: is ;, \s a space, \\ a backslash, \r and \n their characters. */
    static String unescape(String value) {
        if (value.indexOf('\\') < 0) return value;
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < value.length()) {
                char next = value.charAt(++i);
                switch (next) {
                    case ':': out.append(';'); break;
                    case 's': out.append(' '); break;
                    case '\\': out.append('\\'); break;
                    case 'r': out.append('\r'); break;
                    case 'n': out.append('\n'); break;
                    default: out.append(next); break;
                }
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static int color(String value) {
        if (value == null || value.length() != 7 || value.charAt(0) != '#') return -1;
        try {
            return Integer.parseInt(value.substring(1), 16);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Numeric Twitch room-id from IRC tags (digits only), or null. */
    static String validRoomId(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        if (trimmed.isEmpty() || trimmed.length() > 20) return null;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c < '0' || c > '9') return null;
        }
        return trimmed;
    }

    /** A channel name as IRC wants it: lowercase login characters only, or null. */
    public static String channelName(String value) {
        if (value == null) return null;
        String name = value.trim().toLowerCase(java.util.Locale.ROOT);
        if (name.startsWith("#")) name = name.substring(1);
        if (name.isEmpty() || name.length() > 25) return null;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_')) return null;
        }
        return name;
    }
}
