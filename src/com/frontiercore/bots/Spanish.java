package com.frontiercore.bots;

import java.util.HashMap;
import java.util.Map;

/**
 * Spanish lines for the bots that speak it, in two voices:
 * <ul>
 *   <li><b>Paisa</b>: Mexican Spanish slang ("wey", "no mames", "órale", "neta", "chido").</li>
 *   <li><b>Spanglish</b> ("gringo"): a Mexican-American kid mixing English and Spanish.</li>
 * </ul>
 * Each key matches one of {@link BotChat}'s English banks, so a Spanish bot says the same kind of
 * thing in its own words. Every line is "spanish|english": the English is the hover translation.
 */
final class Spanish {

    enum Dialect { PAISA, SPANGLISH }

    private Spanish() {
    }

    /** key -> {paisa lines, spanglish lines}, each "spanish|english" */
    private static final Map<String, String[][]> BANKS = new HashMap<String, String[][]>();

    private static void put(String key, String[] paisa, String[] spanglish) {
        BANKS.put(key, new String[][]{paisa, spanglish});
    }

    static boolean has(String key) {
        return BANKS.containsKey(key);
    }

    static String[] lines(String key, Dialect d) {
        String[][] b = BANKS.get(key);
        return b == null ? null : b[d == Dialect.PAISA ? 0 : 1];
    }

    static {
        put("KILL_NICE", new String[]{
                "buena pelea|good fight", "gg {name}|gg {name}", "estuvo cerca wey|that was close dude", "uff casi me ganas|phew you almost had me",
                "buena {name}|nice one {name}", "gg estuvo sudada|gg that was sweaty", "me quedé a un corazón|i was down to one heart",
                "gg bien jugado|gg well played", "eres bueno {name}|you're good {name}", "respeto|respect", "otra al rato?|another one later?",
                "estuvo chida|that was a fun one"}, new String[]{
                "gg bro estuvo close|gg bro that was close", "good fight {name}|good fight {name}", "casi me ganas lol|you almost beat me lol",
                "gg wey|gg dude", "buena pelea bro|good fight bro", "gg {name} respect|gg {name} respect", "uff barely lol|phew barely lol",
                "estuvo sweaty|that was sweaty"});
        put("KILL_COCKY", new String[]{
                "siéntate|sit down", "muy fácil|too easy", "siguiente|next", "a la otra {name}|maybe next time {name}",
                "ni me tocaste|you didn't even touch me", "calentando apenas|just warming up", "quién sigue|who's next", "adiós {name}|bye {name}",
                "llegaste con el equivocado|you picked the wrong guy", "otro más|another one", "ni cerca wey|not even close dude"}, new String[]{
                "sit wey|sit down dude", "too easy carnal|too easy bro", "adiós {name}|bye {name}", "ni me pegaste lol|you didn't even hit me lol",
                "warm up nomás|just a warm up", "otro más|another one", "not today {name}|not today {name}", "light work wey|light work dude"});
        put("KILL_TOXIC", new String[]{
                "JAJAJA|HAHAHA", "no mames qué malo|no way you're that bad", "estás bien manco|you can't aim at all", "desinstala wey|uninstall dude",
                "{name} es bien malo JAJA|{name} is so bad LOL", "aprende a pelear|learn how to fight", "llórale|cry about it",
                "qué fue eso jaja|what was that lol", "ni el mouse sabes usar|you can't even use your mouse", "vete a creativo {name}|go play creative {name}",
                "bien manco {name}|terrible aim {name}", "qué vergüenza|how embarrassing"}, new String[]{
                "bro eres bien malo lmao|bro you're so bad lmao", "uninstall wey|uninstall dude", "{name} es free elo|{name} is free elo",
                "qué fue eso bro|what was that bro", "cry about it carnal|cry about it bro", "estás manco fr|you can't aim fr",
                "log off {name}|log off {name}", "ni sabes strafear lol|you can't even strafe lol", "embarrassing bro|embarrassing bro"});
        put("KILL_REVENGE", new String[]{
                "te lo dije|told you", "venganza {name}|revenge {name}", "ahora sí|now we're talking", "¿quién se ríe ahora?|who's laughing now?",
                "ya estamos a mano|now we're even", "karma wey|karma dude", "no se me olvida|i don't forget", "uno a uno {name}|1-1 {name}"}, new String[]{
                "told u wey|told you dude", "payback {name}|payback {name}", "karma bro|karma bro", "remember me? jaja|remember me? haha",
                "1-1 {name}|1-1 {name}", "no se me olvida lol|i don't forget lol"});
        put("DEATH_CALM", new String[]{
                "buena|nice", "justo|fair", "me la ganaste|you got me", "bien jugado {name}|well played {name}", "la regué|i messed up",
                "me confié|i got cocky", "a la próxima te gano|i'll get you next time", "ni modo|oh well"}, new String[]{
                "ok me ganaste lol|ok you got me lol", "wp bro|wp bro", "la regué fr|i messed up fr", "i got greedy jaja|i got greedy haha",
                "next time te gano|next time i'll beat you", "ni modo|oh well"});
        put("DEATH_SALTY", new String[]{
                "cómo|how", "qué|what", "no mames|no way", "mi ping|my ping", "pura suerte|pure luck", "estaba a la mitad|i was at half",
                "qué alcance|what reach", "otra vez??|again??", "no fue justo|that wasn't fair", "se me trabó el mouse|my mouse got stuck",
                "me terciaron|i got third partied"}, new String[]{
                "lag wey|lag dude", "mi ping|my ping", "no mames|no way", "otra vez??|again??", "ugh im so tilted|ugh im so tilted",
                "my mouse se trabó|my mouse got stuck", "eso no fue fair|that wasn't fair"});
        put("DEATH_TOXIC", new String[]{
                "pura suerte|pure luck", "trae reach|he's using reach", "estás de hack|you're hacking", "puro lag|just lag",
                "tú y tu autoclicker|you and your autoclicker", "revancha ya {name}|rematch now {name}",
                "disfrútala mientras dure|enjoy it while it lasts", "toca pasto {name}|touch grass {name}"}, new String[]{
                "pura suerte bro|pure luck bro", "ur hacking wey|you're hacking dude", "rematch rn {name}|rematch right now {name}",
                "autoclicker merchant lol|autoclicker merchant lol", "touch grass {name}|touch grass {name}",
                "bet no puedes otra vez|bet you can't do that again"});
        put("CLAPBACK", new String[]{
                "tú estás peor|you're worse", "aguántate|deal with it", "sigue hablando|keep talking", "ok niño|ok kid", "pues 1v1|then 1v1",
                "quién te preguntó|who asked you", "habla cuando ganes una|talk when you win one",
                "te vas a tragar tus palabras|you're gonna eat your words"}, new String[]{
                "cope wey|cope dude", "keep talking bro|keep talking bro", "1v1 then|1v1 then", "ajá ok|uh huh ok",
                "talk when u win one|talk when you win one", "te vas a comer esas palabras|you're gonna eat those words"});
        put("COMPLAINT_REPLY", new String[]{
                "aguántate|deal with it", "sin excusas|no excuses", "sí claro el lag|sure, the lag", "revancha cuando quieras|rematch whenever",
                "fue limpio|it was clean", "no le eches la culpa al ping|don't blame your ping", "enojado?|mad?", "relájate|relax"}, new String[]{
                "no excuses wey|no excuses dude", "sure it was lag lol|sure it was lag lol", "fue clean bro|it was clean bro",
                "relax carnal|relax bro"});
        put("GG_REPLY", new String[]{
                "buena|nice", "igual|you too", "gg estuvo cerca|gg that was close", "gracias|thanks", "otra?|another?"}, new String[]{
                "u too bro|you too bro", "gg wey|gg dude", "ggs rematch?|ggs rematch?"});
        put("STREAK", new String[]{
                "{n} de racha|{n} streak", "{n} kills vámonos|{n} kills let's go", "estoy que ardo|i'm on fire", "quién sigue|who's next",
                "{n} y contando|{n} and counting", "nadie me para|nobody can stop me", "alguien deténgame|somebody stop me"}, new String[]{
                "{n} streak wey|{n} streak dude", "{n} kills vamos|{n} kills let's go", "{n} y contando|{n} and counting",
                "nadie me para lol|nobody can stop me lol", "bounty incoming jaja|bounty incoming haha", "estoy cooking|i'm cooking"});
        put("STREAK_REPLY", new String[]{
                "alguien párelo|somebody stop him", "ya cálmate|calm down already", "vamos por él|let's go get him", "voy {name}|coming {name}",
                "recompensa gratis|free bounty", "qué fastidio|so annoying"}, new String[]{
                "chill wey|chill dude", "voy {name}|coming {name}", "qué annoying|so annoying"});
        put("GREET", new String[]{
                "hola|hi", "qué onda|what's up", "ya llegué|i'm here", "buenas|hey all", "qué tal raza|how's it going everyone",
                "aquí ando|i'm around", "ya volví|i'm back"}, new String[]{
                "qué onda guys|what's up guys", "back from comer|back from eating", "wsg raza|what's good everyone", "buenas|hey all",
                "q onda chat|what's up chat"});
        put("GREET_REPLY", new String[]{
                "qué onda|what's up", "bienvenido|welcome", "hola {name}|hi {name}", "buenas {name}|hey {name}", "quiubo|hey what's up"}, new String[]{
                "qué onda {name}|what's up {name}", "wb carnal|wb bro", "hola|hi"});
        put("BYE", new String[]{
                "me voy|i'm leaving", "nos vemos|see you", "voy a comer|going to eat", "ya me voy a cenar|going to have dinner",
                "al rato vuelvo|back in a bit", "buenas noches raza|good night everyone", "me habla mi jefa|my mom's calling me",
                "ya estuvo por hoy|that's it for today", "a dormir|time to sleep", "hasta mañana|see you tomorrow"}, new String[]{
                "nos vemos|see you", "brb comida|brb food", "mi mom me habla gtg|my mom's calling me gtg", "later raza|later everyone",
                "ya estuvo for today|that's it for today", "cya mañana|see you tomorrow"});
        put("BYE_REPLY", new String[]{
                "nos vemos|see you", "cuídate|take care", "nos vemos {name}|see you {name}", "buenas noches|good night", "al rato|later"}, new String[]{
                "cuídate bro|take care bro", "cya {name}|cya {name}"});
        put("THANKS", new String[]{
                "gracias|thanks", "ah ok|oh ok", "ahh ya|ahh got it", "gracias {name}|thanks {name}", "ah eso era?|oh that's it?",
                "va gracias|ok thanks", "tiene sentido|makes sense"}, new String[]{
                "gracias|thanks", "ty {name}|ty {name}", "ah ok chido|oh ok cool"});
        put("SNARK_BACK", new String[]{
                "órale ok|wow ok", "grosero|rude", "ok pues|ok then", "nadie te preguntó {name}|nobody asked you {name}",
                "le pregunto a otro|i'll ask someone else"}, new String[]{
                "rude wey|rude dude", "le pregunto a otro lol|i'll ask someone else lol"});
        put("SMALL_TALK", new String[]{
                "neta|for real", "simón|yep", "x2|same", "jaja|haha", "igual|same", "ya sé|i know", "nel|nah", "de veras|really",
                "a poco|no way, really?", "tal cual|exactly", "no sé|idk", "puede ser|maybe", "órale|whoa ok"}, new String[]{
                "neta|for real", "simón|yep", "for real wey|for real dude", "x2|same", "jaja|haha", "órale|whoa ok"});
        put("ONE_V_ONE", new String[]{
                "va|ok", "sale|deal", "órale|alright", "después de esta|after this one", "nel estoy bien|nah i'm good", "seguro?|you sure?",
                "en medio|in the middle", "no me vas a ganar|you won't beat me", "dónde|where", "te reto|i challenge you"}, new String[]{
                "sale|deal", "u sure wey?|you sure dude?", "no me ganas lol|you can't beat me lol"});
        put("DM_GREET", new String[]{
                "qué onda|what's up", "hola|hi", "quiubo|hey what's up", "qué tal|how's it going", "buenas|hey"}, new String[]{
                "qué onda|what's up", "hola|hi", "hey qué onda|hey what's up"});
        put("DM_TRASH", new String[]{
                "aguántate|deal with it", "y?|and?", "ok mijo|ok kid", "si tú dices|if you say so", "llórale|cry about it",
                "quién te preguntó|who asked you", "va|sure"}, new String[]{
                "si tú dices|if you say so", "cry about it wey|cry about it dude"});
        put("DM_NICE", new String[]{
                "gracias|thanks", "igualmente|same to you", "te lo agradezco|i appreciate it", "tú también eres bueno|you're good too"}, new String[]{
                "gracias bro|thanks bro", "appreciate it wey|appreciate it dude"});
        put("DM_GENERIC", new String[]{
                "qué|what", "puede ser|maybe", "ocupado ahorita|busy right now", "no sé|idk", "sí|yeah", "nel|nah", "neta|for real",
                "quién eres|who are you"}, new String[]{
                "neta?|for real?", "busy rn wey|busy right now dude"});
        put("BOT_QUESTION", new String[]{
                "simón, soy uno de los bots del server|yep, i'm one of the server's bots",
                "sí soy bot jaja pero igual te parto|yeah i'm a bot haha but i'd still beat you",
                "bot, sí. ¿qué onda?|a bot, yeah. what's up?", "sí wey, bot del server|yeah dude, server bot",
                "soy bot pero con sentimientos jaja|i'm a bot but i have feelings haha"}, new String[]{
                "ya soy uno de los bots del server lol|yeah i'm one of the server's bots lol",
                "bot sí bro, still te gano|a bot yeah bro, still beat you", "yeah soy bot jaja|yeah i'm a bot haha",
                "simón server bot. whats up|yep server bot. what's up"});
        put("REPLY_NAME", new String[]{
                "qué|what", "mande|yes?", "ajá?|uh huh?", "quién|who", "yo?|me?", "qué quieres|what do you want", "qué onda|what's up"}, new String[]{
                "mande|yes?", "qué quieres|what do you want"});
        put("STATUS", new String[]{
                "bien y tú?|good and you?", "tranqui|chill", "bien|good", "nomás aquí|just here", "farmeando|grinding",
                "chilleando en spawn|chilling at spawn", "descansando un rato|taking a break"}, new String[]{
                "good y tú?|good and you?", "not bad wey|not bad dude", "chillin en spawn|chilling at spawn"});
        put("BUSY", new String[]{
                "peleando ahorita|fighting right now", "ocupado jaja|busy haha", "un seg estoy peleando|one sec i'm fighting",
                "en plena pelea|mid fight"}, new String[]{
                "busy wey|busy dude", "1 sec peleando|1 sec fighting"});
        put("TILTED", new String[]{
                "muriendo sin parar jaja|dying nonstop haha", "bien tilteado|super tilted", "no muy bien|not great", "mal día|bad day"}, new String[]{
                "not great wey|not great dude", "bad day bro|bad day bro"});
        put("ROLL", new String[]{
                "en racha|on a streak", "bien, traigo racha|good, i've got a streak", "cocinando ahorita|cooking right now",
                "de lujo la neta|honestly great"}, new String[]{
                "good, traigo streak|good, i've got a streak", "great actually wey|great actually dude"});
        put("ACCEPT", new String[]{
                "va, voy|ok, coming", "sale|deal", "órale vamos|alright let's go", "ya fuiste|you're done", "voy|coming"}, new String[]{
                "say less wey|say less dude", "bet voy|bet coming"});
        put("ACCEPT_OWNER", new String[]{
                "va, pero suave|ok, but go easy", "claro jefe|sure boss", "voy|coming", "vamos|let's go"}, new String[]{
                "sure jefe|sure boss", "bet, go easy jefe|bet, go easy boss"});
        put("DECLINE", new String[]{
                "nel estoy bien|nah i'm good", "al rato|later", "ocupado|busy", "después de esta|after this one", "ahorita no|not right now"}, new String[]{
                "later wey|later dude", "ahorita no|not right now"});
        put("TEAM_NO", new String[]{
                "solo|solo", "nel|nah", "cárgate tú solo|carry yourself"}, new String[]{
                "carry urself wey|carry yourself dude"});
        put("TEAM_YES", new String[]{
                "va|ok", "puede ser|maybe", "nel solo|nah solo", "sale|deal"}, new String[]{
                "sale|deal"});
        put("INSULT_SOFT", new String[]{
                "cálmate|calm down", "aguántate|deal with it", "jaja ok|haha ok", "órale jefe|damn boss", "ok va|ok fine"}, new String[]{
                "chill wey|chill dude", "damn jefe|damn boss"});
        put("COMPLIMENT", new String[]{
                "gracias|thanks", "igual|you too", "te lo agradezco|i appreciate it", "respeto|respect", "gracias gracias|thanks thanks",
                "tú también|you too", "gracias {name}|thanks {name}"}, new String[]{
                "gracias|thanks", "respect wey|respect dude", "gracias {name}|thanks {name}"});
        put("FAREWELL", new String[]{
                "nos vemos|see you", "buenas noches|good night", "al rato|later", "nos vemos {name}|see you {name}"}, new String[]{
                "later wey|later dude", "nos vemos {name}|see you {name}"});
        put("LAUGH", new String[]{
                "jaja|haha", "jajaja|hahaha", "neta|for real", "no mames jaja|no way haha"}, new String[]{
                "jaja|haha", "lmao wey|lmao dude"});
        put("ANNOUNCE", new String[]{
                "vámonos|let's go", "W jefe|W boss", "por fin|finally", "chido|cool", "vamooos|let's gooo"}, new String[]{
                "W jefe|W boss", "lets gooo raza|let's gooo everyone"});
        put("WHERE", new String[]{
                "en spawn|at spawn", "arriba|up top", "en el pit|in the pit", "en medio|in the middle", "abajo|down below"}, new String[]{
                "en spawn|at spawn", "arriba|up top", "in the pit wey|in the pit dude"});
    }
}
