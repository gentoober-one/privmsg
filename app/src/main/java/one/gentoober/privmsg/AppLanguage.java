package one.gentoober.privmsg;

import android.content.Context;

/** App language is independent from the Android system language. */
final class AppLanguage {
    private static final String FILE = "app_language";
    private static final String KEY = "english_us";

    private AppLanguage() { }

    static boolean english(Context context) {
        return context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY, false);
    }

    static void setEnglish(Context context, boolean english) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY, english).apply();
    }

    static String tr(Context context, String text) {
        if (!english(context) || text == null) return text;
        switch (text) {
            case "Configurações": return "Settings";
            case "Idioma": return "Language";
            case "Permitir capturas de tela": return "Allow screenshots";
            case "Ao permitir, conversas e convites podem aparecer em prints, gravações e compartilhamentos de tela.":
                return "When allowed, chats and invitations can appear in screenshots, recordings, and screen sharing.";
            case "Voltar": return "Back";
            default:
                String translated = MainTranslations.translate(text);
                return translated == null ? text : translated;
        }
    }
}
