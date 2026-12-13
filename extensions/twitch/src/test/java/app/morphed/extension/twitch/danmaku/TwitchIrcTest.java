package app.morphed.extension.twitch.danmaku;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class TwitchIrcTest {
    @Test
    public void parsesTaggedMessage() {
        TwitchIrc.Event event = TwitchIrc.parse(
                "@badge-info=;badges=moderator/1;color=#FF0000;display-name=Some\\sUser;"
                        + "emotes=25:0-4;id=abc-123;mod=1;room-id=71092938 :someuser!someuser@someuser.tmi.twitch.tv "
                        + "PRIVMSG #channel :Kappa hello: world",
                "channel");
        assertEquals(TwitchIrc.Event.Kind.MESSAGE, event.kind);
        assertEquals("abc-123", event.message.id);
        assertEquals("someuser", event.message.login);
        assertEquals("Some User", event.message.displayName);
        assertEquals("Kappa hello: world", event.message.text);
        assertEquals(0xFF0000, event.message.color);
        assertEquals("71092938", event.message.roomId);
    }

    @Test
    public void ignoresOtherChannelsAndServerLines() {
        assertEquals(TwitchIrc.Event.Kind.NONE, TwitchIrc.parse(
                ":a!a@a.tmi.twitch.tv PRIVMSG #other :hi", "channel").kind);
        assertEquals(TwitchIrc.Event.Kind.NONE, TwitchIrc.parse(
                ":tmi.twitch.tv 001 justinfan12345 :Welcome, GLHF!", "channel").kind);
        assertEquals(TwitchIrc.Event.Kind.NONE, TwitchIrc.parse(
                ":justinfan12345!justinfan12345@justinfan12345.tmi.twitch.tv JOIN #channel",
                "channel").kind);
    }

    @Test
    public void unwrapsActionAndFallsBackToLogin() {
        TwitchIrc.Event event = TwitchIrc.parse(
                ":a!a@a.tmi.twitch.tv PRIVMSG #channel :\u0001ACTION waves\u0001", "channel");
        assertEquals("waves", event.message.text);
        assertEquals("a", event.message.displayName);
        assertEquals(-1, event.message.color);
    }

    @Test
    public void parsesClearEvents() {
        TwitchIrc.Event delete = TwitchIrc.parse(
                "@login=baduser;target-msg-id=msg-1 :tmi.twitch.tv CLEARMSG #channel :spam",
                "channel");
        assertEquals(TwitchIrc.Event.Kind.DELETE_MESSAGE, delete.kind);
        assertEquals("msg-1", delete.target);

        TwitchIrc.Event timeout = TwitchIrc.parse(
                "@ban-duration=600 :tmi.twitch.tv CLEARCHAT #channel :baduser", "channel");
        assertEquals(TwitchIrc.Event.Kind.CLEAR_USER, timeout.kind);
        assertEquals("baduser", timeout.target);

        TwitchIrc.Event clearAll = TwitchIrc.parse(
                ":tmi.twitch.tv CLEARCHAT #channel", "channel");
        assertEquals(TwitchIrc.Event.Kind.CLEAR_USER, clearAll.kind);
        assertNull(clearAll.target);
    }

    @Test
    public void answersPingAndReconnect() {
        assertEquals(TwitchIrc.Event.Kind.PING,
                TwitchIrc.parse("PING :tmi.twitch.tv", "channel").kind);
        assertEquals(TwitchIrc.Event.Kind.RECONNECT,
                TwitchIrc.parse(":tmi.twitch.tv RECONNECT", "channel").kind);
    }

    @Test
    public void parsesRoomStateRoomId() {
        TwitchIrc.Event event = TwitchIrc.parse(
                "@emote-only=0;followers-only=1440;r9k=0;room-id=71092938;slow=0;subs-only=0 "
                        + ":tmi.twitch.tv ROOMSTATE #xqc",
                "xqc");
        assertEquals(TwitchIrc.Event.Kind.ROOM_STATE, event.kind);
        assertEquals("71092938", event.target);

        assertEquals(TwitchIrc.Event.Kind.NONE, TwitchIrc.parse(
                "@room-id=71092938 :tmi.twitch.tv ROOMSTATE #other", "xqc").kind);
        assertEquals(TwitchIrc.Event.Kind.NONE, TwitchIrc.parse(
                "@room-id=abc :tmi.twitch.tv ROOMSTATE #xqc", "xqc").kind);
        assertEquals(TwitchIrc.Event.Kind.NONE, TwitchIrc.parse(
                "@slow=0 :tmi.twitch.tv ROOMSTATE #xqc", "xqc").kind);
    }

    @Test
    public void validatesChannelNames() {
        assertEquals("some_channel1", TwitchIrc.channelName("Some_Channel1"));
        assertEquals("channel", TwitchIrc.channelName("#channel"));
        assertNull(TwitchIrc.channelName("not a channel"));
        assertNull(TwitchIrc.channelName(""));
        assertNull(TwitchIrc.channelName(null));
    }
}
