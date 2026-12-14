package com.frontiercore.bots;

import com.frontiercore.FrontierCore;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * How bots talk. A server's chat is a handful of personalities, not a wall of bots:
 *
 * <ul>
 *   <li><b>Toxic</b> players are loud: "LOL", "bro ur bad lmfao", "ratio", clap-backs.</li>
 *   <li><b>Aggressive</b> ones are cocky about kills but don't chat much otherwise.</li>
 *   <li><b>Chill</b> ones say gg, small-talk, and answer people's questions.</li>
 *   <li><b>Passive</b> ones barely say a word.</li>
 *   <li><b>Curious</b> ones now and then ask how something works - and get answered.</li>
 * </ul>
 * People talk when something happens to them, mood colours the words, everyone types in their
 * own style, nobody answers instantly, and a pace limit keeps chat readable. Trash talk stays
 * about the game - no slurs, nothing about who someone is - and a bot asked outright whether it's
 * a bot tells the truth.
 */
final class BotChat {

    /** How a bot sounds: each one has its own, so twenty bots don't react the same way. */
    enum Voice {
        HYPE("hype: excitable, loud when things go well, says 'lets go' a lot, gets over losses fast", " LETS GO"),
        DRY("dry and deadpan: few words, sarcastic, almost never excited", ""),
        GRUMPY("grumpy veteran: complains a lot, says things were better before, secretly likes people", " smh"),
        WHOLESOME("wholesome: kind, encourages people, says gg and means it, never trash talks", " :)"),
        TRYHARD("competitive tryhard: talks combos, strafing and cps, always wants a rematch", ""),
        JOKER("class clown: jokes and light teasing, rarely serious for long", " lmao"),
        LAIDBACK("laid back: relaxed, unbothered by dying, 'all good'", ""),
        NERD("mechanics nerd: precise about stats, perks and how things work, likes explaining", ""),
        SHY("shy: short polite replies, a bit awkward, warms up to people slowly", ".."),
        SALTY("salty: blames lag and ping, tilts fast and calms down fast", " ugh"),
        MYTHIC("dramatic: plays up the Greek gods theme, talks about fate, glory and the Forge", "");

        final String describe;
        final String tail;

        Voice(String describe, String tail) {
            this.describe = describe;
            this.tail = tail;
        }
    }

    private static final String[] INTERESTS = {"soccer", "basketball", "anime", "cars", "fishing", "drawing", "cooking",
            "making music", "skateboarding", "history", "school stressing them out", "their dog", "boxing", "horror movies",
            "other block games", "football", "baseball", "lowriders", "video editing", "their little brother always bugging them"};

    /** What share of bots speak Spanish (set from config): half paisa, half Spanglish. */
    static volatile double spanishShare = 0.15;
    private static final Map<UUID, Persona> PERSONAS = new java.util.concurrent.ConcurrentHashMap<UUID, Persona>();

    static Persona personaOf(Bot b) {
        Persona p = PERSONAS.get(b.uuid);
        if (p == null) {
            p = new Persona(b.social, new Random(b.uuid.getMostSignificantBits() ^ 0x5DEECE66DL));
            PERSONAS.put(b.uuid, p);
        }
        return p;
    }

    /** One line about who this bot is, for the AI (chat replies and group chat). */
    static String describe(Bot b) {
        Persona p = personaOf(b);
        return "voice: " + p.voice.describe + "; into " + p.interests + "; "
                + (p.dialect == Spanish.Dialect.PAISA ? "speaks Mexican Spanish (paisa slang: wey, no mames, órale, neta, chido, qué onda)"
                : p.dialect == Spanish.Dialect.SPANGLISH ? "speaks Spanglish (Mexican-American, mixes English and Spanish in the same line)"
                : "speaks English");
    }

    /**
     * Each bot's own way of saying common things, so the same idea comes out different per bot:
     * {token, then that token's variants}. A bot picks ONE variant per token and keeps it for life,
     * so "gg" is always "ggwp" from one bot and "gf" from another - that consistency is its voice.
     * The plain word is listed first (and sometimes repeated) so plenty of bots just talk normally.
     */
    private static final String[][] WORD_VARIANTS = {
            {"u", "u", "u", "you", "yu", "ya"},
            {"you", "you", "u", "ya", "yu"},
            {"ur", "ur", "ur", "your", "yur"},
            {"your", "your", "ur", "yur"},
            {"gg", "gg", "gg", "ggwp", "gf", "g g"},
            {"gf", "gf", "gg", "ggwp"},
            {"lol", "lol", "lol", "lmao", "lmfao", "ahh", "dead", "haha"},
            {"lmao", "lmao", "lol", "lmfao", "dead", "haha"},
            {"nice", "nice", "nice", "clean", "sheesh", "sweaty", "tuff"},
            {"bro", "bro", "bro", "bruh", "gng", "twin", "dawg", "man"},
            {"bruh", "bruh", "bro", "gng", "man", "dawg"},
            {"ez", "ez", "ez", "easy", "ezz", "too easy"},
            {"fr", "fr", "fr", "ong", "deadass", "frfr", "no cap"},
            {"facts", "facts", "facts", "fax", "true", "real"},
            {"yeah", "yeah", "yeah", "ya", "yea", "yh", "yup"},
            {"ya", "ya", "yeah", "yea", "yup", "yh"},
            {"yo", "yo", "yo", "ayo", "yoo", "oi"},
            {"idk", "idk", "idk", "dunno", "no idea"},
            {"rematch", "rematch", "run it back", "run it", "go again"},
            {"omw", "omw", "omw", "coming", "otw"},
            {"sit", "sit", "sit down", "stay down"},
            {"cope", "cope", "cope", "mald", "cry"},
            {"trash", "trash", "trash", "dogwater", "ass", "mid"},
            {"chill", "chill", "chill", "relax", "calm down"},
            {"ty", "ty", "ty", "thanks", "thx", "appreciate it"},
            {"gn", "gn", "gn", "night", "goodnight"},
            {"cya", "cya", "cya", "later", "see ya", "bye"},
            {"next", "next", "next", "whos next", "go next"},
            {"W", "W", "W", "dub", "big W"},
            {"L", "L", "L", "take the L", "ratio"},
    };

    static final class Persona {
        final Voice voice;
        final String interests;
        /** null: speaks English */
        final Spanish.Dialect dialect;
        final double chatty;
        final double toxic;
        final boolean lowercase;
        final double typo;
        final double stretch;
        final String tail;
        final double tailChance;
        final boolean helpful;
        final boolean caps;
        /** This bot's own rendering of common tokens (token -> its chosen variant). */
        final Map<String, String> idiolect = new HashMap<String, String>();
        /** A verbal tic this bot leans on ("ngl", "tbh", "ong"...), empty for many bots. */
        final String filler;
        final double fillerChance;

        Persona(Bot.Social social, Random r) {
            switch (social) {
                case TOXIC: chatty = 0.45 + r.nextDouble() * 0.45; toxic = 0.8 + r.nextDouble() * 0.2; helpful = false; break;
                case AGGRESSIVE: chatty = 0.12 + r.nextDouble() * 0.3; toxic = 0.4 + r.nextDouble() * 0.3; helpful = r.nextBoolean(); break;
                case CHILL: chatty = 0.2 + r.nextDouble() * 0.35; toxic = r.nextDouble() * 0.15; helpful = true; break;
                case PASSIVE: chatty = 0.02 + r.nextDouble() * 0.12; toxic = r.nextDouble() * 0.1; helpful = r.nextDouble() < 0.4; break;
                default: chatty = 0.18 + r.nextDouble() * 0.25; toxic = r.nextDouble() * 0.2; helpful = true; break;
            }
            this.lowercase = r.nextDouble() < 0.75;
            this.typo = r.nextDouble() * 0.12;
            this.stretch = r.nextDouble() * 0.25;
            String[] tails = {"", " lol", " xd", " :)", " lmao", " haha", " .", " !!"};
            this.tail = social == Bot.Social.TOXIC ? (r.nextBoolean() ? " LOL" : " lmfao") : tails[r.nextInt(tails.length)];
            this.tailChance = r.nextDouble() * 0.35 + (social == Bot.Social.TOXIC ? 0.25 : 0);
            this.caps = social == Bot.Social.TOXIC && r.nextDouble() < 0.5;
            Voice[] pool;
            switch (social) {
                case TOXIC: pool = new Voice[]{Voice.SALTY, Voice.JOKER, Voice.TRYHARD, Voice.HYPE, Voice.DRY}; break;
                case AGGRESSIVE: pool = new Voice[]{Voice.TRYHARD, Voice.HYPE, Voice.MYTHIC, Voice.DRY, Voice.GRUMPY}; break;
                case CHILL: pool = new Voice[]{Voice.WHOLESOME, Voice.LAIDBACK, Voice.NERD, Voice.MYTHIC, Voice.JOKER}; break;
                case PASSIVE: pool = new Voice[]{Voice.SHY, Voice.DRY, Voice.LAIDBACK, Voice.GRUMPY}; break;
                default: pool = new Voice[]{Voice.NERD, Voice.WHOLESOME, Voice.SHY, Voice.JOKER, Voice.LAIDBACK}; break;
            }
            this.voice = pool[r.nextInt(pool.length)];
            String a = INTERESTS[r.nextInt(INTERESTS.length)], b = INTERESTS[r.nextInt(INTERESTS.length)];
            this.interests = a.equals(b) ? a : a + " and " + b;
            double lang = r.nextDouble();
            this.dialect = lang < spanishShare / 2 ? Spanish.Dialect.PAISA : lang < spanishShare ? Spanish.Dialect.SPANGLISH : null;
            if (!voice.tail.isEmpty() && r.nextDouble() < 0.6) {
                vtail = voice.tail;
            } else {
                vtail = null;
            }
            // Pick this bot's lasting way of saying each common word, and a verbal tic some bots lean on.
            for (String[] v : WORD_VARIANTS) {
                if (v.length > 1 && r.nextDouble() < 0.8) {   // most bots style most words; some stay plain
                    idiolect.put(v[0].toLowerCase(Locale.ROOT), v[1 + r.nextInt(v.length - 1)]);
                }
            }
            String[] fillers = {"", "", "", "", "", "ngl", "tbh", "lowkey", "honestly", "fr", "bruh", "ong", "deadass"};
            this.filler = fillers[r.nextInt(fillers.length)];
            this.fillerChance = this.filler.isEmpty() ? 0 : 0.08 + r.nextDouble() * 0.14;
        }

        private final String vtail;

        String tail(Random r) {
            if (dialect != null) {
                String[] t = {" jaja", " wey", "", " jajaja", " xd"};
                return t[r.nextInt(t.length)];
            }
            return vtail != null ? vtail : tail;
        }

        /**
         * Rewrites a plain English line in this bot's own voice: swaps common words for the bot's
         * chosen variants and sometimes drops in its verbal tic. Word-for-word, punctuation kept.
         */
        String applyIdiolect(String raw, Random r) {
            if (raw == null || raw.isEmpty() || (idiolect.isEmpty() && filler.isEmpty())) {
                return raw;
            }
            String[] parts = raw.split(" ");
            StringBuilder out = new StringBuilder();
            for (String tok : parts) {
                int end = tok.length();
                while (end > 0 && !Character.isLetterOrDigit(tok.charAt(end - 1))) end--;
                int start = 0;
                while (start < end && !Character.isLetterOrDigit(tok.charAt(start))) start++;
                String core = tok.substring(start, end);
                String repl = core.isEmpty() ? null : idiolect.get(core.toLowerCase(Locale.ROOT));
                if (out.length() > 0) out.append(' ');
                out.append(tok, 0, start).append(repl != null ? repl : core).append(tok.substring(end));
            }
            String s = out.toString();
            if (!filler.isEmpty() && s.length() < 22 && !s.endsWith("?") && r.nextDouble() < fillerChance) {
                s = r.nextDouble() < 0.6 ? s + " " + filler : filler + " " + s;
            }
            return s;
        }
    }

    // ---- English line -> Spanish bank, for the bots that speak Spanish --------------------------

    private static final Map<String, String> EXACT = new HashMap<String, String>();
    private static final List<Object[]> TEMPLATES = new java.util.ArrayList<Object[]>();
    /** Words everyone types the same in any language. */
    private static final java.util.Set<String> KEEP = new java.util.HashSet<String>(java.util.Arrays.asList(
            "gg", "gf", "ggs", "gg wp", "wp", "w", "l", "?", "lol", "k", "ok", "ez", "lmao", "lmfao", "xd", "fr", "bruh", "omw",
            "bet", "1", "next", "cope", "ratio", "pog", "rip", "f", "brb", "gtg", "cya", "yo", "sup", "wb"));

    private static void reg(String key, String... english) {
        for (String e : english) {
            if (e.contains("{")) {
                String rx = java.util.regex.Pattern.quote(e).replace("{name}", "\\E(.+?)\\Q").replace("{n}", "\\E(\\d+)\\Q")
                        .replace("{other}", "\\E(.+?)\\Q");
                TEMPLATES.add(new Object[]{java.util.regex.Pattern.compile("(?i)" + rx), key});
            } else {
                String k = e.toLowerCase(Locale.ROOT);
                if (!EXACT.containsKey(k)) {
                    EXACT.put(k, key);
                }
            }
        }
    }

    /**
     * The Spanish version of a canned English line for this bot, as {spanish, english meaning},
     * or null to say the English line as it is.
     */
    private String[] toSpanish(Persona p, String raw) {
        if (p.dialect == null || raw == null || raw.isEmpty()) {
            return null;
        }
        String low = raw.toLowerCase(Locale.ROOT).trim();
        if (KEEP.contains(low) || p.dialect == Spanish.Dialect.SPANGLISH && rnd.nextDouble() < 0.3) {
            return null;   // Spanglish kids switch back to English all the time
        }
        String key = EXACT.get(low);
        String captured = null;
        if (key == null) {
            for (Object[] t : TEMPLATES) {
                java.util.regex.Matcher m = ((java.util.regex.Pattern) t[0]).matcher(raw);
                if (m.matches()) {
                    key = (String) t[1];
                    captured = m.group(1);
                    break;
                }
            }
        }
        if (key == null) {
            int sp = low.lastIndexOf(' ');
            if (sp > 0 && EXACT.containsKey(low.substring(0, sp))) {   // "yo kronos", "cya kronos"
                key = EXACT.get(low.substring(0, sp));
                captured = raw.substring(sp + 1);
            }
        }
        String[] bank = key == null ? null : Spanish.lines(key, p.dialect);
        if (bank == null) {
            return null;
        }
        java.util.List<String> fit = new java.util.ArrayList<String>();
        for (String line : bank) {
            boolean wants = line.contains("{name}") || line.contains("{n}");
            if (wants == (captured != null) || !wants) {
                fit.add(line);
            }
        }
        if (fit.isEmpty()) {
            return null;
        }
        String[] pair = fit.get(rnd.nextInt(fit.size())).split("\\|", 2);
        String es = pair[0], en = pair.length > 1 ? pair[1] : pair[0];
        if (captured != null) {
            es = es.replace("{name}", captured).replace("{n}", captured);
            en = en.replace("{name}", captured).replace("{n}", captured);
        }
        return new String[]{es, en};
    }

    private static final String[] KILL_NICE = {"gg", "gf", "close one", "nice fight", "gg {name}", "good fight", "that was close",
            "phew", "gg wp", "ggs", "gg that was sweaty", "u almost had me", "close one {name}", "good fight {name}", "barely lol",
            "that was fun", "gg i was 1 heart", "wp {name}", "clean fight", "ur good tho {name}", "respect", "gg rematch later?",
            "that was intense", "ok that was a good one", "gg ur aim is nice"};
    private static final String[] KILL_COCKY = {"ez", "sit", "L", "too easy", "cya", "1", "get good", "go next", "clapped", "ez {name}",
            "nice try", "next", "outplayed", "not even close", "light work", "too slow {name}", "didnt even lose a heart", "free kill",
            "warm up", "thats a kill", "another one", "u ran into the wrong guy", "combo'd", "who else", "sit {name}",
            "not today", "stay down", "bye {name}", "ez combo", "u tried"};
    private static final String[] KILL_TOXIC = {"LOL", "bro ur bad lmfao", "LMFAO", "ur actually so bad", "uninstall", "ratio",
            "ez clap", "cry about it", "who taught u to pvp", "bro thought he had me", "sit down {name}", "ur trash lol",
            "dogwater", "get off the server", "L {name}", "free", "bro what was that", "imagine dying to me", "hold this L",
            "{name} is so bad LOL", "yikes", "u should stick to creative", "lmao get clapped", "{name} is free elo",
            "keep clicking bro", "was that ur best", "bro forgot how to strafe", "tutorial island is that way {name}",
            "ur hotbar is a mess lmao", "log off {name}", "embarrassing", "do u even have a mouse", "u fight like a zombie"};
    private static final String[] KILL_REVENGE = {"told u", "payback", "remember me?", "who's laughing now", "revenge {name}",
            "thats what u get", "now we're even", "how's that feel", "1-1 {name}", "not so ez now huh", "run it back again?",
            "karma {name}", "u had that coming", "back at u", "and thats revenge", "we're even {name}", "i dont forget",
            "my turn {name}", "still think im bad?", "fixed it"};
    private static final String[] DEATH_CALM = {"gg", "gf", "nice", "gg {name}", "fair", "good fight", "ok that was clean", "wp",
            "ur good {name}", "gg i messed up", "fair enough", "nice combo", "ok u got me", "gg ill get u next time", "deserved",
            "well played {name}", "i got greedy", "shouldve healed", "gg that was close", "cant even be mad"};
    private static final String[] DEATH_SALTY = {"how", "lag", "wtf", "bro", "my ping", "?", "lucky", "i was at half",
            "that reach tho", "whatever", "ugh", "no way", "ok sure", "my mouse died", "i got 3rd partied", "how did that hit",
            "i was in a combo", "this server hates me", "again??", "that wasnt fair", "so annoying", "my keyboard", "i got pinned",
            "bro i had pots", "ugh im so tilted"};
    private static final String[] DEATH_TOXIC = {"bro ur so lucky", "reach much?", "ur hacking lol", "ok spammer", "3v1 nice",
            "ur so bad and still won", "only cuz of lag", "clicking 20 cps lmao", "bro is using autoclicker", "cringe",
            "that was so lucky LOL", "ok {name} enjoy it while it lasts", "u got lucky {name}", "rematch me",
            "{name} only wins cuz of lag", "ok sweat", "touch grass {name}", "u only won cuz i was low", "3rd party merchant",
            "no life {name}", "rematch rn {name}", "bet u cant do that again"};
    private static final String[] CLAPBACK = {"ur literally worse", "cope", "u died 3 times this game lol", "says the guy who missed every hit",
            "keep talking", "ok kid", "lmao ok", "1v1 then", "who asked", "sure buddy", "u wish", "ur 0-5 today relax",
            "u got lucky and u know it", "rematch then", "cool story", "talk when u win one", "whatever helps u sleep",
            "come back with full health", "ok and?", "ur gonna eat those words"};
    /** What a killer says back when the bot it killed complains. */
    private static final String[] COMPLAINT_REPLY = {"cope", "no excuses", "sure it was lag", "rematch whenever", "skill issue",
            "it was clean", "dont blame ur ping", "ok buddy", "L", "u had full hp", "nah that was fair", "go again then", "mad?",
            "just get better", "it happens", "lol relax"};
    private static final String[] GG_REPLY = {"gg", "gg", "gf", "ggs", "gg wp", "ty", "u too", "gg close one", "wp", "ggs rematch?"};
    private static final String[] STREAK = {"{n} streak", "{n} kills lets go", "on fire rn", "who's next", "{n} and counting", "cant stop",
            "{n} no deaths", "someone stop me", "{n} lets goo", "bounty incoming", "{n} streak whos next", "im cooking",
            "{n} and i havent healed once", "send someone better"};
    private static final String[] STREAK_REPLY = {"someone stop him", "chill", "go get him", "im coming {name}", "nice", "W",
            "free bounty", "on my way", "hes so annoying", "teaming on {name}?", "cap", "lol"};
    private static final String[] GREET = {"hi", "yo", "back", "hey", "sup", "hii", "yo guys", "hello", "wsg", "im back", "hey all",
            "yo whats good", "back from food", "morning", "gm", "hi chat", "evening guys", "yooo"};
    private static final String[] GREET_REPLY = {"wb", "yo", "hey", "wb {name}", "sup", "hi {name}", "yoo", "welcome back", "hii"};
    private static final String[] BYE = {"gtg", "cya", "bye", "brb food", "gtg dinner", "later", "bye guys", "ok im off", "gn all",
            "night guys", "gtg homework", "be back later", "gtg mom called", "off for now", "ok last game done", "peace",
            "cya tomorrow", "logging off", "thats enough for today", "time to sleep"};
    private static final String[] BYE_REPLY = {"cya", "later", "bye", "cya {name}", "gn", "peace", "later {name}"};
    private static final String[] THANKS = {"ty", "thanks", "oh ok", "ahh ok", "ty {name}", "oh thats it?", "bet thanks", "makes sense",
            "appreciate it", "oh nice"};
    private static final String[] SNARK_BACK = {"wow ok", "rude", "ok then", "nobody asked u {name}", "helpful thanks", "bruh",
            "ill ask someone else", "k"};
    private static final String[] SMALL_TALK_REPLY = {"fr", "facts", "true", "lol", "same", "ikr", "nah", "real", "ya", "for real",
            "lmao", "bro same", "fax", "deadass", "100%", "big true", "lowkey", "kinda", "maybe", "idk about that", "ong"};
    private static final String[] ONE_V_ONE_REPLY = {"sure", "bet", "im down", "after this", "nah im good", "u sure?", "meet mid",
            "u wont win", "ok", "where", "me", "ill 1v1 u", "what kit", "spawn in 10"};

    /**
     * Small conversations between bots: {openers}, {replies to them}, {what the opener says next}.
     * "{other}" in an opener is the bot it's talking to; "{name}" in a reply is the opener's name.
     */
    private static final String[][][] THREADS = {
            {{"anyone wanna 1v1", "1v1 anyone?", "need someone to 1v1", "{other} 1v1?", "{other} fight me"},
                    {"bet", "me", "im down", "where", "sure meet mid", "nah im low", "after this fight", "u sure {name}?"},
                    {"mid in 10", "bet omw", "come pit", "ok dont run", "lets go"}},
            {{"who keeps third partying", "stop 3rd partying me", "every fight gets 3rd partied smh"},
                    {"not me", "its the pit lol", "thats kitpvp", "skill issue", "me sorry lol", "fight somewhere else then"},
                    {"so annoying", "fr", "ill find u", "ok fair"}},
            {{"pit is packed today", "so many people on", "server is so full rn", "this world is stacked"},
                    {"fr its crazy", "ya never seen it this full", "good for the server", "more kills for me", "too many tbh", "W server"},
                    {"love it", "fr", "lag tho", "more gold"}},
            {{"vampire is op", "vampire needs a nerf", "is vampire actually good"},
                    {"nah its fine", "fr nerf it", "its only good if u hit", "golden heads better", "ya its insane", "skill issue"},
                    {"idk its pretty broken", "fair", "ill try heads then", "maybe"}},
            {{"so close to prestige", "almost prestige", "need 2 more levels", "level 79 im so close"},
                    {"W", "lets go", "u got it", "grind it", "nice what prestige", "im so far from that"},
                    {"ty", "2nd prestige", "first one lol", "gonna grind all night"}},
            {{"lag?", "is it lagging", "anyone else lagging", "bro the lag"},
                    {"no", "nah im fine", "a little", "ur wifi", "ya a bit", "its u"},
                    {"weird", "my wifi then", "ok its fine now", "ugh"}},
            {{"who wants to team", "anyone wanna duo", "{other} team?", "need a duo"},
                    {"me", "sure", "nah solo", "teaming is cringe", "ok whats ur name again", "maybe later"},
                    {"bet", "come spawn", "ok", "fine solo then"}},
            {{"electricity is crazy", "who uses electricity", "electricity worth it?"},
                    {"i do", "its decent", "nah vampire better", "ya its good", "only at 30"},
                    {"ok ill try it", "fair", "hmm", "ya"}},
            {{"im so bad today lol", "cant hit anything today", "worst day ever", "i keep dying"},
                    {"same", "happens", "take a break", "lol ur fine", "its the lag", "ur not that bad", "fr me too"},
                    {"ya maybe", "1 more game", "ty", "ugh"}},
            {{"best kit tho", "this kit is so good", "whats the best kit"},
                    {"default is fine", "diamond chest", "facts", "depends", "the one with heads"},
                    {"true", "ya", "ok", "fr"}},
            {{"this map is clean", "the new map is nice", "who built this map"},
                    {"fr its nice", "owner built it", "love the pit", "its huge", "ya its clean"},
                    {"fr", "W map", "big W"}},
            {{"how many kills u guys got", "whats everyone's kd", "kd check"},
                    {"like 40", "dont ask", "2.1", "positive", "not telling", "lol bad", "100+"},
                    {"nice", "same", "lol", "ok"}},
            {{"what time is it for u guys", "anyone else up late", "its so late"},
                    {"3am", "midnight", "same lol", "early here", "too late", "dinner time"},
                    {"lmao", "same", "go sleep", "fr"}},
            {{"bounty on {other}", "someone kill {other}", "{other} is cracked"},
                    {"come get it", "lol", "try", "im not even good", "ty", "good luck"},
                    {"omw", "bet", "lol", "watch"}},
            {{"gold is so slow", "need more gold", "how do yall have so much gold"},
                    {"bounties", "kill streaks", "assists add up", "just grind", "fr slow"},
                    {"oh ok", "true", "makes sense", "ill try"}},
            {{"brb", "afk 2 min", "1 sec"},
                    {"k", "ok", "dont die", "kk"},
                    {"back", "im back", "ok back"}},
            {{"what music u guys listen to", "anyone listening to music"},
                    {"rap", "nothing", "lofi", "same playlist always", "pvp music"},
                    {"nice", "same", "W"}},
            {{"nice server btw", "this server is fun", "best kitpvp server"},
                    {"fr", "facts", "ya its good", "the bots are crazy", "better than the others"},
                    {"fr", "invite ur friends", "W"}},
            {{"{other} ur cracked", "{other} how r u so good", "{other} teach me"},
                    {"ty", "lol not really", "practice", "just strafe", "im not that good", "jitter click"},
                    {"ill try", "teach me pls", "respect", "makes sense"}},
            {{"who just killed me from behind", "who hit me in the back", "rat"},
                    {"me", "not me", "lol", "skill issue", "watch ur back"},
                    {"ok ill remember that", "fr", "next time"}},
    };

    /** {question, keyword, helpful answer, snark} - the answers are true for this server. */
    private static final String[][] QUESTIONS = {
            {"how do u get keys", "key", "kills drop them sometimes, like 7%", "kill people lol"},
            {"whats the forge", "forge", "enchant table at spawn, right click it with a key", "google it"},
            {"how do i prestige", "prestige", "hit level 80 then /prestige", "get good first"},
            {"what does vampire do", "vampire", "heals u every hit u land", "makes u less bad"},
            {"where do u buy perks", "perk", "villager at spawn, the perks guy", "open ur eyes"},
            {"how do u get the avatar stick", "avatar", "genesis map only, side with the olympians and grind favor", "u dont lol"},
            {"what are tokens for", "token", "prestige shop, u get them when u prestige", "nothing for u"},
            {"what level for perks", "level", "30 for helmet and electricity, 50 golden head, 70 vampire", "more than urs"},
            {"is diamond chest worth it", "diamond", "ya but u lose it when u die", "not with ur aim"},
            {"how do golden heads work", "golden head", "right click, instant heal, no eating", "u eat them"},
            {"how do u get gold", "gold", "kills and assists, bounties pay a lot", "kill people"},
            {"whats a bounty", "bounty", "if someone gets a streak u get extra gold for killing them", "free gold"},
            {"how do u bend", "bend", "type /bending, pick water fire earth or air, use the stick out in the biomes not the pit", "figure it out"},
            {"what does the avatar stick do", "avatar stick", "golden stick, all 4 elements, comes with the top rank or 5400 points", "u cant afford it"},
            {"how do i send points", "send points", "/points send name amount", "earn ur own"},
    };
    private static final String[] DM_GREET = {"yo", "hey", "sup", "hi", "wsg", "hey whats up"};
    private static final String[] DM_TRASH = {"ok", "lol", "cope", "and?", "ok buddy", "if u say so", "sure", "cry about it", "L",
            "who asked", "k"};
    private static final String[] DM_NICE = {"ty", "thanks", "u too", "gg", "appreciate it", "ur good too"};
    private static final String[] DM_GENERIC = {"?", "what", "lol", "ok", "maybe", "busy rn", "idk", "yeah", "nah", "hm", "true",
            "fair", "who r u", "huh"};
    private static final String[] DM_HONEST = {"ya im one of the server bots lol", "bot yeah, still clapping tho", "yep server bot. whats up",
            "lol ya im a bot", "yeah im a bot, but i got opinions", "bot, yes. doesnt make me any worse at pvp", "ya bot. anyway what u need"};
    private static final String[] REPLY_NAME = {"?", "what", "yeah?", "huh", "who", "me?", "lol", "what u want", "sup", "hm"};
    // ---- Topic threads: everyone reacting to the same thing ------------------------------------
    private static final String[] HUNT_OPEN = {"someone kill {s}", "{s} is cracked rn", "whos stopping {s}", "bounty on {s} lets go",
            "{s} again??", "everyone go after {s}", "{s} has been farming me", "can someone deal with {s}", "{s} is actually insane today",
            "free bounty on {s} if yall can hit", "{s} keeps running it up", "how is nobody killing {s}", "{s} streak is getting crazy",
            "who wants to team {s}", "{s} killed me 3 times in a row", "ok {s} needs to be stopped", "{s} is the final boss today",
            "im hunting {s}", "{s} is so sweaty", "someone tell {s} to relax"};
    private static final String[] HUNT_SUBJECT = {"come get it", "try me", "line up", "im not even trying", "whos next", "yall cant stop me",
            "keep coming", "send someone better", "free kills", "im right here", "bounty is right here come claim it", "nobody can lol",
            "next", "ill wait", "u wish", "line up one at a time", "im just warming up", "cope"};
    private static final String[] HUNT_CROWD = {"watch", "omw", "on it", "nah hes too good", "ill get him", "teaming him rn", "free bounty",
            "W streak tho", "he got me twice already", "ong", "fr", "im coming {s}", "lets go together", "not me im low", "i almost had him",
            "hes at mid", "hes spamming heads", "go now hes fighting", "respect the grind tho", "bet", "same he one shot me", "lmaooo",
            "hes not that good", "i got this", "everyone mid", "hes lagging trust"};
    private static final String[] ENDED_OPEN = {"finally someone got {s}", "W {k}", "{k} ended it lets go", "{s} is mortal after all",
            "who killed {s}??", "{k} with the clutch", "thank god {s} is gone", "gg {k} that was huge", "bounty claimed by {k} lmao",
            "rip {s} streak", "{k} is the hero today"};
    private static final String[] ENDED_KILLER = {"ez", "told yall", "free bounty", "whos next", "bounty money", "had to do it", "gg {s}",
            "u got lucky until me", "light work", "thanks for the gold {s}"};
    private static final String[] ENDED_VICTIM = {"lag", "ill be back", "it was fun while it lasted", "gg", "ok that was clean", "i was 1 heart",
            "3rd party", "run it back {k}", "watch me do it again", "whatever ill get another"};
    private static final String[] ENDED_CROWD = {"W", "fr", "deserved", "finally", "lets gooo", "lmaoo", "gg", "big W", "huge", "ong",
            "now do it again", "the server is free"};
    /** Thrown at a player who ran up a tree/tower where the bot can't reach them. */
    private static final String[] HIDE_TAUNT = {"come down coward", "nice hiding spot lol", "camping up there huh",
            "cant hide forever", "scared much?", "get down here", "camping in a tree lmao", "typical, run and hide",
            "stay up there then", "L just hiding", "fight me instead of hiding", "hiding wont save u",
            "bro really climbed a tree", "down bad hiding up there", "ok camper", "imagine needing a tower",
            "thats cap just come down", "u cant stay up there all day", "hide and seek champ lol", "ratio + hiding"};

    /** A little conversation about the current topic. @return true if one started */
    private boolean topicThread(BotModule.Handle starter, List<BotModule.Handle> all) {
        String kind = mind.topicKind();
        String s = mind.topicSubjectName();
        if (kind == null || s == null) {
            return false;
        }
        java.util.UUID sid = mind.topicSubject();
        final BotModule.Handle subject = sid == null ? null : module.handleOf(sid);
        final boolean subjectLive = subject != null && subject.entity != null && !subject.entity.dead;
        BotModule.Handle opener = starter;
        if (subject != null && opener == subject) {
            opener = pickOther(all, subject, false);
        }
        if (opener == null) {
            return false;
        }
        final BotModule.Handle o = opener;
        final BotModule.Handle crowd = pickOther(all, o, false);
        if ("hunt".equals(kind)) {
            sayThen(o, pick(HUNT_OPEN).replace("{s}", s), 0, false, () -> {
                if (subjectLive && subject != o && roll(0.6)) {
                    sayThen(subject, pick(HUNT_SUBJECT), 40 + rnd.nextInt(80), true, () -> {
                        if (crowd != null && crowd != subject && roll(0.7)) {
                            sayThen(crowd, pick(HUNT_CROWD).replace("{s}", s), 40 + rnd.nextInt(80), true, null);
                        }
                    });
                } else if (crowd != null && crowd != subject && roll(0.75)) {
                    sayThen(crowd, pick(HUNT_CROWD).replace("{s}", s), 50 + rnd.nextInt(90), true, () -> {
                        if (roll(0.45)) {
                            sayThen(o, pick(HUNT_CROWD).replace("{s}", s), 40 + rnd.nextInt(70), true, null);
                        }
                    });
                }
            });
            return true;
        }
        if ("ended".equals(kind)) {
            final String k = mind.topicOther() == null ? "someone" : mind.topicOther();
            BotModule.Handle killerBot = null;
            for (BotModule.Handle h : all) {
                if (h.brain.gn().equalsIgnoreCase(k)) {
                    killerBot = h;
                    break;
                }
            }
            final BotModule.Handle kb = killerBot;
            sayThen(o, pick(ENDED_OPEN).replace("{s}", s).replace("{k}", k), 0, false, () -> {
                if (kb != null && kb != o && kb.entity != null && !kb.entity.dead && roll(0.6)) {
                    sayThen(kb, pick(ENDED_KILLER).replace("{s}", s), 40 + rnd.nextInt(70), true, null);
                }
                if (subjectLive && subject != o && roll(0.5)) {
                    sayThen(subject, pick(ENDED_VICTIM).replace("{k}", k), 70 + rnd.nextInt(90), true, null);
                } else if (crowd != null && roll(0.6)) {
                    sayThen(crowd, pick(ENDED_CROWD), 60 + rnd.nextInt(80), true, null);
                }
            });
            return true;
        }
        return false;
    }

    private static final String[] REPLY_GG = {"gg", "gg", "gf", "ggs", "gg wp"};

    static {
        reg("KILL_NICE", KILL_NICE);
        reg("KILL_COCKY", KILL_COCKY);
        reg("KILL_TOXIC", KILL_TOXIC);
        reg("KILL_REVENGE", KILL_REVENGE);
        reg("DEATH_CALM", DEATH_CALM);
        reg("DEATH_SALTY", DEATH_SALTY);
        reg("DEATH_TOXIC", DEATH_TOXIC);
        reg("CLAPBACK", CLAPBACK);
        reg("COMPLAINT_REPLY", COMPLAINT_REPLY);
        reg("GG_REPLY", GG_REPLY);
        reg("GG_REPLY", REPLY_GG);
        reg("STREAK", STREAK);
        reg("STREAK_REPLY", STREAK_REPLY);
        reg("GREET", GREET);
        reg("GREET_REPLY", GREET_REPLY);
        reg("BYE", BYE);
        reg("BYE_REPLY", BYE_REPLY);
        reg("THANKS", THANKS);
        reg("SNARK_BACK", SNARK_BACK);
        reg("SMALL_TALK", SMALL_TALK_REPLY);
        reg("ONE_V_ONE", ONE_V_ONE_REPLY);
        reg("DM_GREET", DM_GREET);
        reg("DM_TRASH", DM_TRASH);
        reg("DM_NICE", DM_NICE);
        reg("DM_GENERIC", DM_GENERIC);
        reg("BOT_QUESTION", DM_HONEST);
        reg("REPLY_NAME", REPLY_NAME);
        reg("STATUS", "chillin at spawn", "just hanging", "taking a break", "vibing", "good u?", "chillin", "good", "not bad", "grinding");
        reg("BUSY", "fighting rn", "busy lol", "1 sec fighting", "mid fight");
        reg("TILTED", "dying nonstop lol", "tilted ngl", "not great", "bad day");
        reg("ROLL", "on a roll", "good, got a streak", "cooking rn", "great actually");
        reg("ACCEPT_OWNER", "bet, go easy", "sure owner");
        reg("ACCEPT", "bet omw", "say less", "ur done", "coming", "lets go");
        reg("DECLINE", "nah im good", "later", "busy", "after this", "not rn");
        reg("TEAM_NO", "solo only", "nah", "carry urself");
        reg("TEAM_YES", "sure", "maybe", "nah solo");
        reg("INSULT_SOFT", "lol ok", "damn owner", "ok fair", "chill");
        reg("COMPLIMENT", "ty", "thanks", "u too", "appreciate it", "respect", "ty ty", "ur good too", "thx", "gg ty", "appreciate u", "u too {name}");
        reg("FAREWELL", "bye", "gn", "cya {name}");
        reg("LAUGH", "haha", "dead");
        reg("ANNOUNCE", "W owner", "finally", "lets gooo", "W update");
        reg("WHERE", "spawn", "at spawn", "top", "pit", "mid", "in the pit", "bottom");
    }

    private final FrontierCore plugin;
    private final BotModule module;
    private final Random rnd = new Random();
    private long nextGlobal;
    private long nextReply;   // player-facing replies wait only on each other, not the general chatter
    private long nextAmbient;
    private long nextQuestion;
    /** Event lines (kills, deaths, streaks, hellos, byes) share a pace, so conversations have room. */
    private long nextEvent;
    private long nextBye;
    private long nextGreet;
    private long nextRevenge;
    /** The last lines anyone said, server-wide: thousands of bots shouldn't all say "gn". */
    private final java.util.Deque<String> globalRecent = new java.util.ArrayDeque<String>();

    private final BotAI ai;
    /** The last few lines of public chat, for context. */
    private final java.util.Deque<String> chatLog = new java.util.ArrayDeque<String>();
    /** Per bot and player: their recent back-and-forth. */
    private final Map<String, java.util.Deque<String>> convo = new HashMap<String, java.util.Deque<String>>();

    private final BotMind mind;

    BotChat(FrontierCore plugin, BotModule module) {
        this.plugin = plugin;
        this.module = module;
        this.ai = new BotAI(plugin);
        spanishShare = Math.max(0, Math.min(1, plugin.getConfig().getDouble("bots.chat.spanish-share", 0.15)));
        this.mind = new BotMind(plugin, module, ai);
    }

    BotAI ai() {
        return ai;
    }

    BotMind mind() {
        return mind;
    }

    /** Plays an AI-written burst: each line waits for the one before, with reading and typing time. */
    private void playBurst(final List<Object[]> lines, final int index) {
        if (index >= lines.size()) {
            return;
        }
        final BotModule.Handle h = (BotModule.Handle) lines.get(index)[0];
        final String text = (String) lines.get(index)[1];
        aiLine = true;
        sayThen(h, text, index == 0 ? 0 : 40 + rnd.nextInt(90), index > 0, () -> playBurst(lines, index + 1));
        aiLine = false;
    }

    /** Set while queueing an AI line, so the scorer knows who wrote it. */
    private boolean aiLine;
    private final java.util.Set<String> aiTexts = new java.util.HashSet<String>();

    Persona persona(Bot b) {
        return personaOf(b);
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("bots.chat.enabled", true) && !Bukkit.getOnlinePlayers().isEmpty();
    }

    /** One event line every few seconds at most; the rest of chat is people talking to each other. */
    private boolean eventSlot() {
        long now = module.now();
        if (now < nextEvent) {
            return false;
        }
        nextEvent = now + 50 + rnd.nextInt(110);
        return true;
    }

    void onKill(final BotModule.Handle killer, final String victimName, boolean revenge) {
        Persona p = persona(killer.brain);
        if (!roll(p.chatty * 0.5 + (revenge ? 0.15 : 0) + (p.toxic > 0.75 ? 0.25 : 0)) || !eventSlot()) {
            return;
        }
        long now = module.now();
        if (revenge && now < nextRevenge) {
            revenge = false;   // revenge lines are special: not every few seconds
        }
        if (revenge) {
            nextRevenge = now + 20L * (60 + rnd.nextInt(90));
        }
        final String[] bank = revenge ? KILL_REVENGE : p.toxic > 0.75 ? KILL_TOXIC
                : (p.toxic + killer.brain.mood * 0.3 > 0.5 ? KILL_COCKY : KILL_NICE);
        final String line = pick(bank).replace("{name}", com.frontiercore.souls.GodNames.byName(victimName));
        final BotModule.Handle victim = module.handleByName(victimName);
        sayThen(killer, line, 20 + rnd.nextInt(40), false, victim == null ? null : () -> {
            // The one who died answers: gg back, a clap-back, or a complaint.
            Persona vp = persona(victim.brain);
            String reply;
            if (bank == KILL_NICE) {
                reply = roll(0.55) ? pick(GG_REPLY) : null;
            } else if (bank == KILL_TOXIC || bank == KILL_REVENGE) {
                reply = roll(vp.toxic * 0.7 + 0.25) ? pick(vp.toxic > 0.5 ? CLAPBACK : DEATH_SALTY) : null;
            } else {
                reply = roll(0.3 + vp.toxic * 0.4) ? pick(vp.toxic > 0.5 ? CLAPBACK : DEATH_SALTY) : null;
            }
            if (reply != null) {
                reply = reply.replace("{name}", killer.brain.gn());
                final String r = reply;
                sayThen(victim, r, 40 + rnd.nextInt(80), true, () -> converse(victim, killer, r, 1));
            }
        });
    }

    void onDeath(final BotModule.Handle dead, String killerName) {
        Persona p = persona(dead.brain);
        if (!roll(p.chatty * 0.45 + (p.toxic > 0.75 ? 0.2 : 0)) || !eventSlot()) {
            return;
        }
        final String[] bank = p.toxic > 0.75 ? DEATH_TOXIC : (dead.brain.mood < -0.35 || p.toxic > 0.5) ? DEATH_SALTY : DEATH_CALM;
        final String line = pick(bank).replace("{name}", com.frontiercore.souls.GodNames.byName(killerName));
        final BotModule.Handle killer = module.handleByName(killerName);
        sayThen(dead, line, 15 + rnd.nextInt(40), false, killer == null ? null : () -> {
            // The killer hears it: a gg back for a gg, a reply to the excuses.
            if (bank == DEATH_CALM ? roll(0.5) : roll(0.35 + persona(killer.brain).toxic * 0.4)) {
                final String r = (bank == DEATH_CALM ? pick(GG_REPLY) : pick(COMPLAINT_REPLY)).replace("{name}", dead.brain.gn());
                sayThen(killer, r, 40 + rnd.nextInt(80), true, () -> converse(killer, dead, r, 1));
            }
        });
    }

    void onStreak(final BotModule.Handle h, int streak) {
        if (com.frontiercore.kitpvp.StreakMilestones.announce(streak) && roll(persona(h.brain).chatty * 0.6) && eventSlot()) {
            sayThen(h, pick(STREAK).replace("{n}", String.valueOf(streak)), 30 + rnd.nextInt(40), false, () -> {
                BotModule.Handle other = pickOther(module.handlesNear(h), h, false);
                if (other != null && roll(0.45)) {
                    sayThen(other, pick(STREAK_REPLY).replace("{name}", h.brain.gn()), 50 + rnd.nextInt(80), true, null);
                }
            });
        }
    }

    /** A bot gave up chasing a player who perched out of reach: sometimes it taunts them for hiding. */
    void onPlayerHiding(final BotModule.Handle h, String playerName) {
        if (!enabled() || h.entity == null || h.entity.dead || !roll(persona(h.brain).chatty * 0.5 + 0.35) || !eventSlot()) {
            return;
        }
        String line = pick(HIDE_TAUNT).replace("{name}", com.frontiercore.souls.GodNames.byName(playerName));
        sayThen(h, line, 12 + rnd.nextInt(28), false, null);
    }

    void onLogin(final BotModule.Handle h) {
        long now = module.now();
        if (now >= nextGreet && roll(persona(h.brain).chatty * 0.35) && eventSlot()) {
            nextGreet = now + 20L * (25 + rnd.nextInt(40));
            sayThen(h, pick(GREET), 60 + rnd.nextInt(120), false, () -> {
                BotModule.Handle other = pickOther(module.handlesNear(h), h, false);
                if (other != null && roll(0.4)) {
                    sayThen(other, pick(GREET_REPLY).replace("{name}", h.brain.gn().toLowerCase(Locale.ROOT)),
                            40 + rnd.nextInt(80), true, null);
                }
            });
        }
    }

    boolean onLogout(BotModule.Handle h) {
        long now = module.now();
        if (now < nextBye || now < nextGlobal || !roll(persona(h.brain).chatty * 0.45) || !eventSlot()) {
            return false;   // one goodbye every minute or so, not a wall of "gn"
        }
        nextBye = now + 20L * (45 + rnd.nextInt(60));
        String line = pick(BYE);
        if (sayNow(h, line)) {
            final String byeName = h.brain.gn();
            BotModule.Handle other = pickOther(module.handlesNear(h), h, false);
            if (other != null && roll(0.35)) {
                sayThen(other, pick(BYE_REPLY).replace("{name}", byeName.toLowerCase(Locale.ROOT)), 40 + rnd.nextInt(60), true, null);
            }
            return true;
        }
        return false;
    }

    /**
     * Bot to bot: {@code from} just said {@code said} to {@code to}; maybe {@code to} answers, and
     * then maybe {@code from} again - a short back-and-forth, like people in chat.
     */
    private void converse(final BotModule.Handle from, final BotModule.Handle to, String said, final int depth) {
        if (depth >= 4 || to == null || to.entity == null || to.entity.dead || to == from) {
            return;
        }
        String lower = said.toLowerCase(Locale.ROOT).trim();
        Intent intent = understand(lower);
        if (intent == Intent.LAUGH || intent == Intent.AGREE || (intent == Intent.GENERIC && depth >= 2)) {
            return;   // "lol" / "fr" ends a conversation
        }
        if (!roll(depth <= 1 ? 0.55 : 0.35)) {
            return;
        }
        final String reply = replyText(to.brain, from.brain.uuid, from.brain.gn(), lower, intent, true, false, false);
        if (reply == null || said(to.brain, reply)) {
            return;
        }
        sayThen(to, reply, 40 + rnd.nextInt(90), true, () -> converse(to, from, reply, depth + 1));
    }

    // =============================================================================================
    // The mind: hear -> pay attention? -> understand -> decide -> answer (or stay quiet) -> act
    // =============================================================================================

    enum Intent { BOT_QUESTION, GAME_QUESTION, ASK_LEVEL, ASK_KD, ASK_STATUS, ASK_WHERE, ASK_TOP, CHALLENGE, TEAM, INSULT,
        COMPLIMENT, GREETING, FAREWELL, LAUGH, ANNOUNCE, AGREE, GENERIC }

    /** Who said what last in public, so "lol yeah" right after a bot spoke counts as a reply to it. */
    private BotModule.Handle lastSpeaker;
    private long lastSpokeAt;
    /** Per bot: its recent lines, so it doesn't repeat itself. */
    private final Map<UUID, java.util.Deque<String>> recent = new HashMap<UUID, java.util.Deque<String>>();

    void onPublicChat(Player sender, String message, Iterable<BotModule.Handle> bots) {
        mind.noteRealChat(com.frontiercore.souls.GodNames.of(sender), message);
        hear(sender, message, null, bots);
    }

    private static final java.util.regex.Pattern directIdentityQuestion = java.util.regex.Pattern.compile(
        "(?iu)^[\\s\\p{Punct}]*(?:(?:hey|yo|bro|dude)[\\s\\p{Punct}]+)?"
        + "(?:(?:(?:are|r)\\s+)?(?:you|u|ur)\\s+(?:(?:actually|really|even)\\s+)?"
        + "(?:(?:a|an)\\s+)?(?:server\\s+)?(?:bot|robot|npc|ai|human|real(?:\\s+(?:person|player))?)"
        + "|(?:bot|npc|ai)\\s*\\?)(?:\\s+(?:bro|dude|or what|or nah|or not))?[\\s\\p{Punct}]*$");

    void onDirectMessage(Player from, BotModule.Handle bot, String message) {
        if (message != null && directIdentityQuestion.matcher(message).matches()) return;
        hear(from, message, bot, null);
    }

    /**
     * One message, from a real player, in public chat or as a DM. Only the bots it concerns
     * actually "read" it: the one it's addressed to, a few when the owner speaks, a couple of
     * personalities that fit for everything else.
     */
    private void hear(Player sender, String message, BotModule.Handle dmTo, Iterable<BotModule.Handle> bots) {
        if (!enabled()) {
            return;
        }
        String lower = message.toLowerCase(Locale.ROOT).trim();
        Intent intent = understand(lower);
        boolean owner = plugin.staff().hasRole(sender, com.frontiercore.models.StaffRole.OWNER)
                || (plugin.staff().member(sender.getUniqueId()) != null
                && plugin.staff().member(sender.getUniqueId()).role() == com.frontiercore.models.StaffRole.OWNER);

        if (dmTo == null) {
            log(com.frontiercore.souls.GodNames.of(sender) + (owner ? " (owner)" : "") + ": " + message);
        }
        if (dmTo != null) {
            respond(dmTo, sender, lower, intent, true, owner, true, false);
            return;
        }
        // Addressed to someone: by name, or a reply to the bot that just spoke.
        BotModule.Handle addressed = null;
        List<BotModule.Handle> awake = new java.util.ArrayList<BotModule.Handle>();
        for (BotModule.Handle h : bots) {
            if (h.entity == null || h.entity.dead) {
                continue;
            }
            awake.add(h);
            String name = h.brain.gn().toLowerCase(Locale.ROOT);
            if (addressed == null && (lower.contains(name) || (name.length() >= 5 && lower.contains(name.substring(0, 5))))) {
                addressed = h;
            }
        }
        if (addressed == null && lastSpeaker != null && module.now() - lastSpokeAt < 300 && intent != Intent.ANNOUNCE
                && !lower.contains("@") && (lower.split(" ").length <= 6)) {
            addressed = lastSpeaker;   // "lol same", "nah", "who asked" right after a bot spoke
        }
        if (addressed != null) {
            respond(addressed, sender, lower, intent, true, owner, false, false);
            return;
        }
        if (intent == Intent.GAME_QUESTION) {
            String[] q = matchQuestion(lower);
            if (q != null) {
                answer(q, awake, null);
            }
            return;
        }
        // Not addressed to anyone: several bots notice a real player's message, a couple answer,
        // and if nobody would have, one awake bot is made to - a real player always gets a reply.
        int readers = owner ? 4 + rnd.nextInt(4) : 3 + rnd.nextInt(3);
        int cap = owner ? 3 : 2;
        java.util.Collections.shuffle(awake, rnd);
        int replies = 0;
        for (BotModule.Handle h : awake) {
            if (readers-- <= 0 || replies >= cap) {
                break;
            }
            if (respond(h, sender, lower, intent, false, owner, false, false)) {
                replies++;
            }
        }
        if (replies == 0) {
            for (BotModule.Handle h : awake) {
                if (h.brain.activity == Bot.Activity.AFK) {
                    continue;
                }
                if (respond(h, sender, lower, intent, false, owner, false, true)) {
                    break;
                }
            }
        }
    }

    /** What the message is, roughly the way a person would read it. */
    static Intent understand(String m) {
        if (looksLikeBotQuestion(m)) return Intent.BOT_QUESTION;
        if (m.matches(".*\\b(eres|es|sos) (un |una )?(bot|ia|npc|robot|real|humano|persona)\\b.*")) return Intent.BOT_QUESTION;
        if (m.matches("^(hola|qu[eé] onda|q onda|buenas|quiubo|qu[eé] tal|qu[eé] pedo)\\b.*")) return Intent.GREETING;
        if (m.matches(".*\\b(c[oó]mo est[aá]s|qu[eé] haces|c[oó]mo te va|todo bien)\\b.*")) return Intent.ASK_STATUS;
        if (m.matches(".*\\b(d[oó]nde est[aá]s|d[oó]nde andas)\\b.*")) return Intent.ASK_WHERE;
        if (m.matches(".*\\b(x1|pelea conmigo|te reto|un 1v1)\\b.*")) return Intent.CHALLENGE;
        if (m.matches(".*\\b(manco|malo|basura|noob|pendejo|tonto)\\b.*")) return Intent.INSULT;
        if (m.matches(".*\\b(buena|bien jugado|eres bueno|crack)\\b.*")) return Intent.COMPLIMENT;
        if (m.matches(".*\\b(adi[oó]s|me voy|nos vemos|buenas noches)\\b.*")) return Intent.FAREWELL;
        if (m.matches("^(ja(ja)+|jsjs+|xd+)\\b.*")) return Intent.LAUGH;
        if (m.matches(".*\\b(1v1|1 v 1|duel|fight me|square up|meet me|1v1 me)\\b.*")) return Intent.CHALLENGE;
        if (m.matches(".*\\b(what|wat|whats)\\b.*\\b(lvl|level|prestige)\\b.*\\b(u|you|ur)\\b.*")
                || m.matches(".*\\b(ur|your|u)\\b.*\\b(lvl|level)\\b.*\\?.*")) return Intent.ASK_LEVEL;
        if (m.matches(".*\\b(kd|k/d|kdr|kills)\\b.*\\?.*") || m.matches(".*\\b(whats|what's) ur (kd|k/d)\\b.*")) return Intent.ASK_KD;
        if (m.matches(".*\\b(how r u|how are you|how are u|wyd|what are you doing|u good|you good|hows it going|how u doing)\\b.*"))
            return Intent.ASK_STATUS;
        if (m.matches(".*\\b(where r u|where are you|where u at|where you at|wya)\\b.*")) return Intent.ASK_WHERE;
        if (m.matches(".*\\b(who'?s|who is) (the )?(best|top|winning|cracked|goated)\\b.*")) return Intent.ASK_TOP;
        if (matchQuestion(m) != null && isQuestion(m)) return Intent.GAME_QUESTION;
        if (m.matches(".*\\b(team|teaming|wanna team|duo|squad up)\\b.*")) return Intent.TEAM;
        if (m.matches(".*\\b(ez|trash|noob|bad|garbage|dogwater|sit|cope|ratio|cringe|bozo|clown|l)\\b.*")) return Intent.INSULT;
        if (m.matches(".*\\b(gg|gf|wp|nice|good job|gj|ur good|you're good|ur cracked|respect|clean)\\b.*")) return Intent.COMPLIMENT;
        if (m.matches("^(hi|hey|hello|yo|sup|wsg|hii+|heyy+|good morning|gm)\\b.*")) return Intent.GREETING;
        if (m.matches(".*\\b(bye|gtg|gn|good night|cya|later|leaving)\\b.*")) return Intent.FAREWELL;
        if (m.matches("^(lol|lmao|lmfao|xd|haha+|bruh|dead)\\b.*")) return Intent.LAUGH;
        if (m.matches(".*\\b(update|event|new map|giveaway|restart|announcement|added|coming soon|season|wipe)\\b.*"))
            return Intent.ANNOUNCE;
        if (m.matches("^(ya|yes|yeah|yep|true|facts|fr|real|exactly)\\b.*")) return Intent.AGREE;
        return Intent.GENERIC;
    }

    /**
     * One bot decides whether to answer and what to say - from its personality, mood, history
     * with the speaker, what it's doing right now, and its real stats. @return true if it replies
     */
    private boolean respond(BotModule.Handle h, Player sender, String lower, Intent intent, boolean directed, boolean owner, boolean dm, boolean force) {
        Persona p = persona(h.brain);
        Bot b = h.brain;
        if (!force && b.activity == Bot.Activity.AFK && rnd.nextDouble() < 0.9) {
            return false;   // not at the keyboard
        }
        Bot.Relation rel = b.memory.get(sender.getUniqueId());
        double grudge = rel == null ? 0 : rel.grudge;
        boolean busy = b.mode == Bot.Mode.ENGAGE || b.mode == Bot.Mode.RETREAT;
        if (directed || force) {
            String echo = echoRequest(lower);
            if (echo != null) {
                boolean clean = echoClean(echo, owner);
                String out = clean ? echo : pick(new String[]{"nah im good", "lol no", "not saying that", "nice try", "nope"});
                int d = 10 + rnd.nextInt(30);
                if (dm) {
                    dm(h, sender, out, d);
                } else {
                    sayThen(h, out, d, true, null, true);
                }
                remember(b, sender, lower, out, dm);
                return true;
            }
        }
        // Will it answer at all?
        double want = directed ? 0.9 : 0.14 + p.chatty * 0.4;
        if (owner) want += directed ? 0.25 : 0.2;   // people notice when the owner talks
        if (busy) want -= directed ? 0.25 : 0.1;    // mid-fight: maybe later, maybe never
        if (intent == Intent.BOT_QUESTION || intent == Intent.CHALLENGE) want += 0.2;
        if (intent == Intent.INSULT && directed) want += p.toxic * 0.4;
        if (intent == Intent.GENERIC && !directed) want *= 0.7;
        if (!force && rnd.nextDouble() > want) {
            return false;
        }
        boolean overheard = !directed && !dm && intent != Intent.LAUGH && intent != Intent.AGREE
                && ai.dailyAllowance() >= 0.3 && rnd.nextDouble() < 0.6;
        if ((aiWorthy(intent, directed, owner, dm) || overheard || force) && ai.readyForPlayer()) {
            final boolean wasBusy = busy;
            ai.ask(context(h, sender, lower, directed, owner, dm), (text, action) -> {
                String problem = text == null || text.isEmpty() ? null : mind.replyProblem(text, owner);
                if (problem != null) {
                    mind.rejectReply(text, problem);   // remembered as a bad example for next time
                }
                if (text == null || problem != null) {
                    speak(h, sender, lower, intent, directed, owner, dm);   // API down, capped or off-limits: rules reply
                    return;
                }
                if (text.isEmpty() || h.entity == null || h.entity.dead) {
                    return;   // it chose to stay quiet
                }
                act(h.brain, sender, action, owner);
                remember(h.brain, sender, lower, text, dm);
                int delay = 10 + rnd.nextInt(wasBusy ? 120 : 40);   // the API call already took a moment
                if (dm) {
                    dm(h, sender, text, delay);
                } else {
                    sayThen(h, text, delay, true, null, true);   // reply to a real player: jumps the queue
                }
            });
            return true;
        }
        return speak(h, sender, lower, intent, directed, owner, dm);
    }

    private static final java.util.regex.Pattern SAY_CMD = java.util.regex.Pattern.compile(
        "(?i)\\b(?:say|repeat|type)\\s+(?:the\\s+word\\s+)?[\"']?([\\p{L}0-9][\\p{L}0-9 !?.,']{0,22})[\"']?\\s*$");

    /** If the message asks a bot to "say X" / "repeat X", the short phrase to parrot, else null. */
    private String echoRequest(String lower) {
        java.util.regex.Matcher m = SAY_CMD.matcher(lower);
        return m.find() ? m.group(1).trim() : null;
    }

    /** A phrase is safe to parrot only if it carries no command, ping, link or off-limits wording. */
    private boolean echoClean(String phrase, boolean owner) {
        if (phrase.isEmpty() || phrase.length() > 24) {
            return false;
        }
        if (phrase.contains("/") || phrase.contains("@") || phrase.contains("http")
                || phrase.contains(".gg") || phrase.contains(".com") || phrase.contains(".net") || phrase.contains("www")) {
            return false;   // never parrot a command, a ping or a link
        }
        return mind.replyProblem(phrase, owner) == null;   // reuse the slur / safety filter
    }

    /** The messages worth a smart reply: aimed at the bot, a DM, or the owner talking. */
    private static boolean aiWorthy(Intent intent, boolean directed, boolean owner, boolean dm) {
        if (intent == Intent.LAUGH || intent == Intent.AGREE) {
            return false;
        }
        return dm || directed || owner;
    }

    /** Applies what the bot decided to do about the speaker. */
    private void act(Bot b, Player sender, String action, boolean owner) {
        if ("accept_1v1".equals(action)) {
            b.challenge(sender.getUniqueId());
        } else if ("hold_grudge".equals(action)) {
            b.insultedBy(sender.getUniqueId(), owner ? 2 : 10);
        } else if ("forgive".equals(action)) {
            Bot.Relation r = b.memory.get(sender.getUniqueId());
            if (r != null) {
                r.grudge = Math.max(0, r.grudge - 20);
            }
        }
    }

    private void log(String line) {
        chatLog.addLast(BotAI.clean(line));
        while (chatLog.size() > 10) {
            chatLog.removeFirst();
        }
    }

    private void remember(Bot b, Player who, String theySaid, String iSaid, boolean dm) {
        String k = b.uuid + Conversation.separator(dm) + who.getUniqueId();
        java.util.Deque<String> q = convo.get(k);
        if (q == null) {
            q = new java.util.ArrayDeque<String>();
            convo.put(k, q);
        }
        q.addLast(com.frontiercore.souls.GodNames.of(who) + ": " + BotAI.clean(theySaid));
        q.addLast(b.name + " (you): " + iSaid);
        while (q.size() > 16) {
            q.removeFirst();
        }
    }

    /** Everything the bot "knows" right now, as plain text for the model. */
    private String context(BotModule.Handle h, Player sender, String message, boolean directed, boolean owner, boolean dm) {
        Bot b = h.brain;
        Persona p = persona(b);
        String nl = String.valueOf((char) 10);
        StringBuilder c = new StringBuilder();
        com.frontiercore.kitpvp.PlayerStats st = plugin.kitpvp() == null ? null : plugin.kitpvp().stats(b.uuid);
        c.append("You are ").append(b.name).append(". Personality: ").append(b.social.name().toLowerCase(Locale.ROOT))
                .append(p.toxic > 0.7 ? " (trash talker)" : p.helpful ? " (helpful)" : "")
                .append(p.chatty < 0.15 ? ", rarely talks" : p.chatty > 0.5 ? ", very chatty" : "")
                .append(". Skill: ").append(b.tier.name().toLowerCase(Locale.ROOT)).append(", ")
                .append(b.style.name().toLowerCase(Locale.ROOT)).append(" playstyle.").append(nl)
                .append("Who you are: ").append(describe(b)).append(".").append(nl);
        String guide = mind.talkGuide();
        if (!guide.isEmpty()) {
            c.append("How real players here talk (learned from their chat): ").append(guide).append(nl);
        }
        if (st != null) {
            c.append("Your stats: level ").append(st.level).append(st.prestige > 0 ? ", prestige " + st.prestige : "")
                    .append(", ").append(st.kills).append(" kills, ").append(st.deaths).append(" deaths, K/D ")
                    .append(String.format(Locale.US, "%.2f", st.kdr())).append(", streak ").append(st.streak)
                    .append(" (best ").append(st.bestStreak).append(")").append(nl);
        }
        String doing = b.activity == Bot.Activity.AFK ? "half AFK" : b.activity == Bot.Activity.HANG ? "hanging out at spawn"
                : b.mode == Bot.Mode.ENGAGE && b.target != null ? "fighting " + com.frontiercore.souls.GodNames.of(b.target.getUniqueID(), b.target.getName())
                : b.mode == Bot.Mode.RETREAT ? "running away low on health" : b.state == Bot.State.SPAWN_IDLE ? "at spawn" : "roaming the pit";
        c.append("Right now: ").append(doing).append(". Mood: ")
                .append(b.mood < -0.4 ? "tilted" : b.mood > 0.4 ? "on a roll" : "normal").append(nl);
        Bot.Relation rel = b.memory.get(sender.getUniqueId());
        if (rel != null) {
            c.append("With ").append(com.frontiercore.souls.GodNames.of(sender)).append(": they killed you ").append(rel.killedMe).append("x, you killed them ")
                    .append(rel.iKilled).append("x, grudge ").append(Math.round(rel.grudge)).append("/100").append(nl);
        }
        com.frontiercore.kitpvp.PlayerStats ss = plugin.kitpvp() == null ? null : plugin.kitpvp().stats(sender.getUniqueId());
        c.append("Speaker: ").append(com.frontiercore.souls.GodNames.of(sender)).append(owner ? " (the server OWNER)" : "")
                .append(ss != null ? ", level " + ss.level + (ss.prestige > 0 ? " prestige " + ss.prestige : "") + ", " + ss.kills + " kills" : "")
                .append(nl);
        String top = module.topKiller();
        if (top != null) {
            c.append("Most kills online: ").append(top).append(nl);
        }
        if (!dm && !chatLog.isEmpty()) {
            c.append("Recent public chat (oldest first):").append(nl);
            for (String line : chatLog) {
                c.append("  ").append(line).append(nl);
            }
        }
        java.util.Deque<String> q = convo.get(b.uuid + Conversation.separator(dm) + sender.getUniqueId());
        if (q != null && !q.isEmpty()) {
            c.append("Your earlier conversation with ").append(com.frontiercore.souls.GodNames.of(sender)).append(":").append(nl);
            for (String line : q) {
                c.append("  ").append(line).append(nl);
            }
        }
        c.append(dm ? "They sent you a private message: " : directed ? "They said to you in public chat: "
                : "They said in public chat (not to you specifically, you just noticed it): ")
                .append(BotAI.clean(message)).append(nl)
                .append("Write ").append(b.name).append("'s reply.");
        return c.toString();
    }

    /** The rules-only reply (and the fallback when the AI is off, capped or down). */
    private boolean speak(BotModule.Handle h, Player sender, String lower, Intent intent, boolean directed, boolean owner, boolean dm) {
        Bot b = h.brain;
        boolean busy = b.mode == Bot.Mode.ENGAGE || b.mode == Bot.Mode.RETREAT;
        String reply = replyText(b, sender.getUniqueId(), com.frontiercore.souls.GodNames.of(sender), lower, intent, directed, owner, true);
        if (reply == null || said(b, reply)) {
            return false;
        }
        remember(b, sender, lower, reply, dm);
        int delay = (directed ? 30 : 50) + rnd.nextInt(busy ? 160 : 80);   // mid-fight replies come late
        if (dm) {
            dm(h, sender, reply, delay);
        } else {
            sayThen(h, reply, delay, true, null, true);   // reply to a real player: jumps the queue
        }
        return true;
    }

    /** What this bot would answer to that line (from a player, or another bot when human is false). */
    private String replyText(Bot b, UUID senderId, String name, String lower, Intent intent, boolean directed, boolean owner,
                             boolean human) {
        Persona p = persona(b);
        Bot.Relation rel = b.memory.get(senderId);
        double grudge = rel == null ? 0 : rel.grudge;
        boolean busy = b.mode == Bot.Mode.ENGAGE || b.mode == Bot.Mode.RETREAT;
        com.frontiercore.kitpvp.PlayerStats st = plugin.kitpvp() == null ? null : plugin.kitpvp().stats(b.uuid);
        boolean toxicNow = p.toxic > 0.7 || (p.toxic > 0.4 && (b.mood < -0.4 || grudge > 30));
        boolean polite = owner && !toxicNow;
        String reply;
        switch (intent) {
            case BOT_QUESTION:
                reply = pick(DM_HONEST);
                break;
            case GAME_QUESTION: {
                String[] q = matchQuestion(lower);
                reply = q == null ? pick(DM_GENERIC) : (p.helpful && !toxicNow ? q[2] : q[3]);
                break;
            }
            case ASK_LEVEL:
                reply = st == null ? "idk lol" : pick(new String[]{"lvl " + st.level, "im " + level(st), level(st) + " rn",
                        "level " + st.level + (st.prestige > 0 ? " prestige " + com.frontiercore.kitpvp.KitPvpModule.roman(st.prestige) : ""),
                        "only " + st.level + " lol"});
                break;
            case ASK_KD:
                reply = st == null ? "dont ask" : pick(new String[]{String.format(Locale.US, "%.2f", st.kdr()) + " kd",
                        st.kills + " kills " + st.deaths + " deaths", "like " + String.format(Locale.US, "%.1f", st.kdr()),
                        st.kdr() >= 1 ? "positive at least" : "dont look at it lol"});
                break;
            case ASK_STATUS:
                reply = b.activity == Bot.Activity.HANG ? pick(new String[]{"chillin at spawn", "just hanging", "taking a break", "vibing"})
                        : busy ? pick(new String[]{"fighting rn", "busy lol", "1 sec fighting", "mid fight"})
                        : b.mood < -0.4 ? pick(new String[]{"dying nonstop lol", "tilted ngl", "not great", "bad day"})
                        : b.mood > 0.4 ? pick(new String[]{"on a roll", "good, got a streak", "cooking rn", "great actually"})
                        : pick(new String[]{"good u?", "chillin", "good", "not bad", "grinding"});
                break;
            case ASK_WHERE:
                reply = b.state == Bot.State.SPAWN_IDLE ? pick(new String[]{"spawn", "at spawn", "top"})
                        : pick(new String[]{"pit", "mid", "in the pit", "bottom"});
                break;
            case ASK_TOP: {
                String top = module.topKiller();
                reply = top == null ? "nobody yet" : top.equalsIgnoreCase(b.name) ? pick(new String[]{"me obviously", "me lol", "u looking at him"})
                        : pick(new String[]{top, top + " ngl", "prob " + top, top + " is cracked"});
                break;
            }
            case CHALLENGE: {
                boolean accepts = b.social != Bot.Social.PASSIVE && (rnd.nextDouble() < 0.4 + p.toxic * 0.3 + (grudge > 20 ? 0.3 : 0)
                        || polite);
                if (accepts) {
                    reply = polite ? pick(new String[]{"bet, go easy", "sure owner", "omw", "lets go"})
                            : pick(new String[]{"bet omw", "omw", "say less", "ur done", "coming", "bet"});
                    if (human) {
                        b.challenge(senderId);   // and it actually comes for you
                    }
                } else {
                    reply = pick(new String[]{"nah im good", "later", "busy", "after this", "not rn"});
                }
                break;
            }
            case TEAM:
                reply = toxicNow ? pick(new String[]{"solo only", "nah", "carry urself"}) : pick(new String[]{"sure", "maybe", "nah solo",
                        "ok", "bet"});
                break;
            case INSULT:
                if (directed && human) {
                    b.insultedBy(senderId, polite ? 2 : 10);   // takes it personally
                }
                reply = polite ? pick(new String[]{"lol ok", "damn owner", "ok fair", "chill"})
                        : toxicNow ? pick(CLAPBACK) : pick(new String[]{"ok", "lol", "?", "chill", "k", "cope"});
                break;
            case COMPLIMENT:
                reply = pick(new String[]{"ty", "thanks", "u too", "gg", "appreciate it", "respect", "ty ty", "ur good too",
                        "thx", "gg ty", "appreciate u", "u too " + name.toLowerCase(Locale.ROOT)});
                break;
            case GREETING:
                reply = rnd.nextBoolean() ? pick(DM_GREET) : pick(DM_GREET) + " " + name.toLowerCase(Locale.ROOT);
                break;
            case FAREWELL:
                reply = pick(new String[]{"cya", "bye", "gn", "later", "cya " + name.toLowerCase(Locale.ROOT)});
                break;
            case LAUGH:
                reply = pick(new String[]{"lol", "lmao", "xd", "fr", "bruh"});
                break;
            case ANNOUNCE:
                reply = owner ? pick(new String[]{"W", "lets go", "W owner", "pog", "finally", "lets gooo", "W update"})
                        : pick(SMALL_TALK_REPLY);
                break;
            case AGREE:
                reply = pick(SMALL_TALK_REPLY);
                break;
            default:
                reply = directed ? (toxicNow ? pick(DM_TRASH) : pick(DM_GENERIC)) : pick(SMALL_TALK_REPLY);
        }
        return reply;
    }

    private static String level(com.frontiercore.kitpvp.PlayerStats st) {
        return st.prestige > 0 ? com.frontiercore.kitpvp.KitPvpModule.roman(st.prestige) + "-" + st.level : String.valueOf(st.level);
    }

    /** Has it said this exact thing recently? (People don't repeat themselves word for word.) */
    private boolean said(Bot b, String line) {
        java.util.Deque<String> q = recent.get(b.uuid);
        if (q == null) {
            q = new java.util.ArrayDeque<String>();
            recent.put(b.uuid, q);
        }
        if (q.contains(line)) {
            return true;
        }
        q.addFirst(line);
        while (q.size() > 6) {
            q.removeLast();
        }
        return false;
    }

    /** The background chatter: hangers-out talk most, curious ones ask, and people answer each other. */
    void ambient(long tick, List<BotModule.Handle> bots) {
        if (!enabled() || tick < nextAmbient || bots.isEmpty()) {
            return;
        }
        nextAmbient = tick + 10L * (10 + rnd.nextInt(30));
        if (mind.wantsPack()) {
            mind.requestPack(bots, lines -> playBurst(lines, 0));
            return;
        }
        BotModule.Handle speaker = null;
        double best = 0;
        for (BotModule.Handle h : bots) {
            if (h.entity == null || h.entity.dead || h.brain.activity == Bot.Activity.AFK) {
                continue;
            }
            double s = PublicSpeakers.score(persona(h.brain).chatty * rnd.nextDouble() * (h.brain.activity == Bot.Activity.HANG ? 3 : 1), h);
            if (s > best) {
                best = s;
                speaker = h;
            }
        }
        if (speaker == null || best < 0.12) {
            return;
        }
        final BotModule.Handle asker = speaker;
        final List<BotModule.Handle> near = module.handlesNear(asker);
        if (mind.topic() != null && rnd.nextDouble() < 0.75 && topicThread(asker, bots)) {
            return;
        }
        if (asker.brain.social == Bot.Social.CURIOUS && tick >= nextQuestion && rnd.nextDouble() < 0.5) {
            nextQuestion = tick + 20L * (90 + rnd.nextInt(240));   // confused people, but not constantly
            final String[] q = QUESTIONS[rnd.nextInt(QUESTIONS.length)];
            sayThen(asker, q[0] + (rnd.nextBoolean() ? "?" : ""), 0, false, () -> answer(q, near, asker));
            return;
        }
        // A small conversation: someone starts it, someone answers, the first one follows up.
        final String[][] thread = THREADS[rnd.nextInt(THREADS.length)];
        final BotModule.Handle replier = pickOther(near, asker, false);
        String opener = pick(thread[0]);
        if (opener.contains("{other}")) {
            if (replier == null) {
                return;
            }
            opener = opener.replace("{other}", replier.brain.gn());
        }
        final boolean named = replier != null && opener.contains(replier.brain.gn());
        sayThen(asker, opener, 0, false, () -> {
            if (replier == null || !roll(named ? 0.85 : 0.6 + persona(replier.brain).chatty * 0.3)) {
                return;
            }
            final String reply = pick(thread[1]).replace("{name}", asker.brain.gn());
            sayThen(replier, reply, 50 + rnd.nextInt(100), true, () -> {
                if (roll(0.55)) {
                    sayThen(asker, pick(thread[2]).replace("{name}", replier.brain.gn()), 40 + rnd.nextInt(80), true, null);
                }
                BotModule.Handle third = pickOther(near, asker, false);
                if (third != null && third != replier && roll(0.25)) {
                    sayThen(third, pick(rnd.nextBoolean() ? thread[1] : SMALL_TALK_REPLY).replace("{name}", asker.brain.gn()),
                            90 + rnd.nextInt(120), true, null);
                }
            });
        });
    }

    /** Someone asked how something works: another player answers, and the asker reacts. */
    private boolean answer(final String[] q, Iterable<BotModule.Handle> bots, final BotModule.Handle asker) {
        final BotModule.Handle replier = pickOther(bots, asker, true);
        if (replier == null || !roll(0.75)) {
            return false;
        }
        Persona p = persona(replier.brain);
        final boolean helpful = p.helpful && rnd.nextDouble() > p.toxic * 0.6;
        sayThen(replier, helpful ? q[2] : q[3], 80 + rnd.nextInt(140), true, asker == null ? null : () -> {
            if (roll(0.5)) {
                sayThen(asker, pick(helpful ? THANKS : SNARK_BACK).replace("{name}", replier.brain.gn()),
                        40 + rnd.nextInt(60), true, null);
            }
        });
        return true;
    }

    private BotModule.Handle pickOther(Iterable<BotModule.Handle> bots, BotModule.Handle not, boolean helpful) {
        BotModule.Handle best = null;
        double bestScore = 0;
        for (BotModule.Handle h : bots) {
            if (h == not || h.entity == null || h.entity.dead || h.brain.activity == Bot.Activity.AFK) {
                continue;
            }
            Persona p = persona(h.brain);
            double s = (p.chatty + 0.05 + (helpful && p.helpful ? 0.4 : 0)) * rnd.nextDouble();
            if (s > bestScore) {
                bestScore = s;
                best = h;
            }
        }
        return best;
    }

    private static boolean isQuestion(String lower) {
        return lower.endsWith("?") || lower.matches("^(how|what|whats|where|wheres|why|is|are|can|do|does|who)\\b.*");
    }

    private static String[] matchQuestion(String lower) {
        for (String[] q : QUESTIONS) {
            if (lower.contains(q[1])) {
                return q;
            }
        }
        return null;
    }

    private static boolean looksLikeBotQuestion(String lower) {
        return lower.matches(".*\\b(r u|are you|are u|ur|you|u)\\b.*\\b(a )?(bot|ai|npc|real|human|robot|fake)\\b.*")
                || lower.matches(".*\\b(bot|npc|ai)\\s*\\?.*");
    }

    private boolean fought(BotModule.Handle h, Player p) {
        Bot.Relation r = h.brain.memory.get(p.getUniqueId());
        return r != null && (r.killedMe > 0 || r.iKilled > 0 || r.grudge > 3);
    }

    private boolean roll(double chance) {
        return enabled() && rnd.nextDouble() < Math.max(0, Math.min(1, chance));
    }

    private void say(final BotModule.Handle h, String raw, int reactTicks) {
        sayThen(h, raw, reactTicks, false, null);
    }

    /**
     * Says a line after reacting and "typing" it. {@code reply} lines (answers in a conversation)
     * wait their turn when chat is busy instead of being dropped; {@code after} runs once the
     * line has actually been said, so whoever it was aimed at can answer.
     */
    private void sayThen(final BotModule.Handle h, String raw, int reactTicks, final boolean reply, final Runnable after) {
        sayThen(h, raw, reactTicks, reply, after, false);
    }

    private void sayThen(final BotModule.Handle h, String raw, int reactTicks, final boolean reply, final Runnable after,
                         final boolean priority) {
        final String text = aiLine ? raw : style(persona(h.brain), raw);
        if (aiLine) {
            aiTexts.add(text);
        }
        long typing = Math.round(text.length() * (2.2 + rnd.nextDouble() * 1.8));
        attempt(h, text, reply, after, priority ? 8 : 4, Math.max(1, reactTicks + typing), priority);
    }

    private void attempt(final BotModule.Handle h, final String text, final boolean reply, final Runnable after,
                         final int triesLeft, long delay, final boolean priority) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!enabled() || h.entity == null || h.entity.dead) {
                return;
            }
            long now = module.now();
            // A reply aimed at a real player jumps the queue: it waits only on other replies
            // (nextReply), not on the constant bot-to-bot chatter (nextGlobal), so a real player
            // is never drowned out no matter how much the bots are talking among themselves.
            long until = priority ? nextReply : nextGlobal;
            if (now < until) {
                if ((reply || priority) && triesLeft > 0) {
                    attempt(h, text, reply, after, triesLeft - 1, until - now + 5 + rnd.nextInt(20), priority);
                }
                return;
            }
            nextGlobal = now + 15 + rnd.nextInt(30);
            if (priority) {
                nextReply = now + 6 + rnd.nextInt(10);
            }
            if (Conversation.repeated(text, aiTexts)) {
                return;
            }
            plugin.chat().sayAs(h.entity.getBukkitEntity(), text);
            PublicSpeakers.heard(h);
            log(h.brain.gn() + ": " + text);
            mind.onSaid(h.brain.gn(), text, aiTexts.remove(text));
            lastSpeaker = h;
            lastSpokeAt = now;
            if (after != null) {
                after.run();
            }
        }, Math.max(1, delay));
    }

    private boolean sayNow(BotModule.Handle h, String raw) {
        if (h.entity != null && !h.entity.dead && enabled()) {
            if (Conversation.repeated(raw, aiTexts)) {
                return false;
            }
            plugin.chat().sayAs(h.entity.getBukkitEntity(), style(persona(h.brain), raw));
            PublicSpeakers.heard(h);
            nextGlobal = module.now() + 15 + rnd.nextInt(30);
            return true;
        }
        return false;
    }

    /** A random line, but lines the scorer has learned to prefer come up more (and stale ones less). */
    private String weighted(String[] bank) {
        double total = 0;
        double[] w = new double[bank.length];
        for (int i = 0; i < bank.length; i++) {
            w[i] = mind.weight(bank[i]);
            total += w[i];
        }
        double r = rnd.nextDouble() * total;
        for (int i = 0; i < bank.length; i++) {
            r -= w[i];
            if (r <= 0) {
                return bank[i];
            }
        }
        return bank[bank.length - 1];
    }

    private void dm(final BotModule.Handle h, final Player to, String raw, int reactTicks) {
        final String text = style(persona(h.brain), raw);
        long typing = Math.round(text.length() * (2.2 + rnd.nextDouble() * 1.8));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (to.isOnline() && h.entity != null && !h.entity.dead) {
                plugin.chat().botMessage(h.entity.getBukkitEntity(), to, text);
            }
        }, Math.max(1, reactTicks + typing));
    }

    private String style(Persona p, String raw) {
        String english = BotAI.takeMeaning(raw);   // an AI line: already in the bot's language
        if (english == null) {
            String[] es = toSpanish(p, raw);
            if (es != null) {
                raw = es[0];
                english = es[1];
            }
        }
        String out = styleText(p, raw);
        if (english != null && !english.isEmpty() && !english.equalsIgnoreCase(raw)) {
            BotAI.rememberMeaning(out, english);
        }
        return out;
    }

    private String styleText(Persona p, String raw) {
        String s = raw;
        if (p.dialect == null) {
            s = p.applyIdiolect(s, rnd);   // say it in this bot's own words (English lines only)
        }
        if (p.caps && rnd.nextDouble() < 0.2 && s.length() <= 14) {
            s = s.toUpperCase(Locale.ROOT);
        } else if (!p.lowercase && s.length() > 1 && rnd.nextDouble() < 0.7 && !s.equals(s.toUpperCase(Locale.ROOT))) {
            s = Character.toUpperCase(s.charAt(0)) + s.substring(1);
        }
        if (rnd.nextDouble() < p.stretch && s.length() <= 6) {
            char last = s.charAt(s.length() - 1);
            if (Character.isLetter(last)) {
                StringBuilder b = new StringBuilder(s);
                for (int i = 0; i < 1 + rnd.nextInt(3); i++) {
                    b.append(last);
                }
                s = b.toString();
            }
        }
        if (s.length() > 4 && rnd.nextDouble() < p.typo) {
            int i = 1 + rnd.nextInt(s.length() - 2);
            char[] c = s.toCharArray();
            char t = c[i];
            c[i] = c[i + 1];
            c[i + 1] = t;
            s = new String(c);
        }
        if (rnd.nextDouble() < p.tailChance && s.length() < 24 && !s.endsWith("?")) {
            s = s + p.tail(rnd);
        }
        return s;
    }

    /** A line from the bank that nobody on the server said lately. */
    private String pick(String[] bank) {
        String line = weighted(bank);
        for (int i = 0; i < 8 && globalRecent.contains(line); i++) {
            line = weighted(bank);
        }
        globalRecent.remove(line);
        globalRecent.addFirst(line);
        while (globalRecent.size() > 120) {
            globalRecent.removeLast();
        }
        return line;
    }
}
