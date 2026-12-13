package app.morphed.extension.twitch.danmaku;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class EmoteParserTest {
    @Test
    public void parses7tvChannelAndGlobalEmotes() {
        String channelJson = "{"
                + "\"id\":\"71092938\","
                + "\"emote_set\":{"
                + "  \"emotes\":["
                + "    {\"id\":\"01FNEX\",\"name\":\"ClapAlias\",\"flags\":0,"
                + "     \"data\":{\"id\":\"01FNEX\",\"name\":\"peepoClap\",\"flags\":0,\"animated\":true,"
                + "      \"host\":{\"url\":\"//cdn.7tv.app/emote/01FNEX\",\"files\":["
                + "        {\"name\":\"1x.avif\",\"width\":32,\"height\":32,\"format\":\"AVIF\"},"
                + "        {\"name\":\"2x.webp\",\"width\":64,\"height\":64,\"format\":\"WEBP\"},"
                + "        {\"name\":\"2x.gif\",\"width\":64,\"height\":64,\"format\":\"GIF\"}"
                + "      ]}}},"
                + "    {\"id\":\"01ZW\",\"name\":\"notL\",\"flags\":1,"
                + "     \"data\":{\"id\":\"01ZW\",\"name\":\"notL\",\"flags\":256,\"animated\":false,"
                + "      \"host\":{\"url\":\"//cdn.7tv.app/emote/01ZW\",\"files\":["
                + "        {\"name\":\"1x.png\",\"width\":32,\"height\":32,\"format\":\"PNG\"}"
                + "      ]}}}"
                + "  ]"
                + "}}";

        List<Emote> channel = EmoteParser.parse7tvChannel(channelJson);
        assertEquals(2, channel.size());

        Emote first = channel.get(0);
        assertEquals("ClapAlias", first.name);
        assertEquals("01FNEX", first.id);
        assertEquals(Emote.Provider.SEVEN_TV, first.provider);
        assertEquals("https://cdn.7tv.app/emote/01FNEX/2x.webp", first.imageUrl);
        assertTrue(first.animated);
        assertFalse(first.zeroWidth);
        assertEquals(64, first.width);
        assertEquals(64, first.height);

        Emote second = channel.get(1);
        assertEquals("notL", second.name);
        assertEquals("https://cdn.7tv.app/emote/01ZW/1x.png", second.imageUrl);
        assertFalse(second.animated);
        assertTrue(second.zeroWidth);

        String globalJson = "{\"emotes\":["
                + "{\"id\":\"01G\",\"name\":\"PETPET\",\"flags\":0,"
                + " \"data\":{\"id\":\"01G\",\"name\":\"PETPET\",\"flags\":256,\"animated\":true,"
                + "  \"host\":{\"url\":\"//cdn.7tv.app/emote/01G\",\"files\":["
                + "    {\"name\":\"2x.avif\",\"width\":64,\"height\":64,\"format\":\"AVIF\"},"
                + "    {\"name\":\"3x.webp\",\"width\":96,\"height\":96,\"format\":\"WEBP\"}"
                + "  ]}}}"
                + "]}";
        List<Emote> global = EmoteParser.parse7tvGlobal(globalJson);
        assertEquals(1, global.size());
        assertEquals("PETPET", global.get(0).name);
        assertEquals("https://cdn.7tv.app/emote/01G/3x.webp", global.get(0).imageUrl);
        assertTrue(global.get(0).zeroWidth);
        assertTrue(global.get(0).animated);
    }

    @Test
    public void parsesBttvChannelAndGlobalSkippingModifiers() {
        String channelJson = "{"
                + "\"channelEmotes\":["
                + "  {\"id\":\"chan1\",\"code\":\"EZ\",\"imageType\":\"png\",\"animated\":false,\"width\":40,\"height\":28}"
                + "],"
                + "\"sharedEmotes\":["
                + "  {\"id\":\"shared1\",\"code\":\"EZ\",\"imageType\":\"png\",\"animated\":false},"
                + "  {\"id\":\"shared2\",\"code\":\"Clap\",\"imageType\":\"gif\",\"animated\":true}"
                + "]}";
        List<Emote> channel = EmoteParser.parseBttvChannel(channelJson);
        assertEquals(3, channel.size());
        // sharedEmotes come first so channelEmotes override them when merged into a map.
        assertEquals("shared1", channel.get(0).id);
        assertEquals("Clap", channel.get(1).name);
        assertTrue(channel.get(1).animated);
        assertEquals("https://cdn.betterttv.net/emote/shared2/2x.webp", channel.get(1).imageUrl);
        assertEquals("chan1", channel.get(2).id);
        assertEquals(40, channel.get(2).width);
        assertEquals(28, channel.get(2).height);

        String globalJson = "["
                + "{\"id\":\"mod1\",\"code\":\"c!\",\"imageType\":\"png\",\"animated\":false,\"modifier\":true},"
                + "{\"id\":\"g1\",\"code\":\"SourPls\",\"imageType\":\"gif\",\"animated\":true,\"modifier\":false}"
                + "]";
        List<Emote> global = EmoteParser.parseBttvGlobal(globalJson);
        assertEquals(1, global.size());
        assertEquals("SourPls", global.get(0).name);
        assertTrue(global.get(0).animated);
        assertEquals(Emote.Provider.BTTV, global.get(0).provider);
    }

    @Test
    public void parsesFfzChannelAndGlobalWithAnimatedAndDefaultSets() {
        String channelJson = "{"
                + "\"room\":{\"set\":135169},"
                + "\"sets\":{"
                + "  \"135169\":{\"emoticons\":["
                + "    {\"id\":246878,\"name\":\"WideHard\",\"width\":50,\"height\":20,\"modifier\":false,"
                + "     \"urls\":{\"1\":\"https://cdn.frankerfacez.com/emote/246878/1\","
                + "               \"2\":\"//cdn.frankerfacez.com/emote/246878/2\"}},"
                + "    {\"id\":739826,\"name\":\"fallDamage\",\"width\":32,\"height\":32,\"modifier\":false,"
                + "     \"urls\":{\"2\":\"https://cdn.frankerfacez.com/emote/739826/2\"},"
                + "     \"animated\":{\"1\":\"https://cdn.frankerfacez.com/emote/739826/animated/1\","
                + "                   \"2\":\"https://cdn.frankerfacez.com/emote/739826/animated/2\"}}"
                + "  ]}"
                + "}}";
        List<Emote> channel = EmoteParser.parseFfzChannel(channelJson);
        assertEquals(2, channel.size());
        assertEquals("WideHard", channel.get(0).name);
        assertEquals("246878", channel.get(0).id);
        assertEquals("https://cdn.frankerfacez.com/emote/246878/2", channel.get(0).imageUrl);
        assertFalse(channel.get(0).animated);
        assertEquals(50, channel.get(0).width);
        assertEquals(20, channel.get(0).height);

        assertEquals("fallDamage", channel.get(1).name);
        assertEquals("https://cdn.frankerfacez.com/emote/739826/animated/2", channel.get(1).imageUrl);
        assertTrue(channel.get(1).animated);

        String globalJson = "{"
                + "\"default_sets\":[3],"
                + "\"sets\":{"
                + "  \"3\":{\"emoticons\":["
                + "    {\"id\":6,\"name\":\"YooHoo\",\"width\":28,\"height\":34,\"modifier\":false,"
                + "     \"urls\":{\"1\":\"https://cdn.frankerfacez.com/emote/6/1\"}},"
                + "    {\"id\":723890,\"name\":\"ffzW\",\"width\":32,\"height\":32,\"modifier\":true,"
                + "     \"urls\":{\"2\":\"https://cdn.frankerfacez.com/emote/723890/2\"}}"
                + "  ]},"
                + "  \"999\":{\"emoticons\":["
                + "    {\"id\":99,\"name\":\"NotDefault\",\"width\":32,\"height\":32,\"modifier\":false,"
                + "     \"urls\":{\"2\":\"https://cdn.frankerfacez.com/emote/99/2\"}}"
                + "  ]}"
                + "}}";
        List<Emote> global = EmoteParser.parseFfzGlobal(globalJson);
        assertEquals(1, global.size());
        assertEquals("YooHoo", global.get(0).name);
        assertEquals("https://cdn.frankerfacez.com/emote/6/1", global.get(0).imageUrl);
    }

    @Test
    public void handlesMalformedOrErrorPayloadsGracefully() {
        assertTrue(EmoteParser.parse7tvChannel(null).isEmpty());
        assertTrue(EmoteParser.parse7tvChannel("not json").isEmpty());
        assertTrue(EmoteParser.parse7tvChannel("{\"status\":\"Not Found\"}").isEmpty());
        assertTrue(EmoteParser.parseBttvChannel("{\"message\":\"user not found\"}").isEmpty());
        assertTrue(EmoteParser.parseBttvGlobal("{}").isEmpty());
        assertTrue(EmoteParser.parseFfzChannel("[]").isEmpty());
        assertTrue(EmoteParser.parseFfzGlobal("").isEmpty());
    }
}
