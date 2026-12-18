// Writes icu.json for tools/make_numwords.py: number words 0..999, multipliers and the decimal word for
// Organa's 12 languages, from the Unicode CLDR spell-out rules in ICU4J (Android does not expose these to apps).
// Run: java -cp icu4j.jar tools/MakeNumWords.java icu.json, then python tools/make_numwords.py icu.json android/app/src/main/assets/numwords.json
import com.ibm.icu.text.RuleBasedNumberFormat;
import com.ibm.icu.util.ULocale;
import java.nio.file.*;
import java.util.*;

public class MakeNumWords {
    static String q(String s) { return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""; }
    public static void main(String[] a) throws Exception {
        String[] langs = {"en-IN", "hi-IN", "bn-IN", "mr-IN", "te-IN", "ta-IN", "gu-IN", "ur-IN", "kn-IN", "or-IN", "ml-IN", "pa-IN"};
        StringBuilder out = new StringBuilder("{\n");
        for (int li = 0; li < langs.length; li++) {
            String l = langs[li];
            RuleBasedNumberFormat f = new RuleBasedNumberFormat(ULocale.forLanguageTag(l), RuleBasedNumberFormat.SPELLOUT);
            String seven = f.format(7);
            boolean has = l.startsWith("en") || !(seven.equals("seven") || seven.matches(".*[0-9].*"));
            System.err.println(l + " " + (has ? "ok" : "NO RULES") + " 7=" + seven + " 140=" + f.format(140) + " 2.4=" + f.format(2.4) + " 1000=" + f.format(1000) + " 100000=" + f.format(100000));
            out.append("  ").append(q(l)).append(": ");
            if (!has) { out.append("null"); } else {
                out.append("{\"n\": [");
                for (int n = 0; n < 1000; n++) out.append(n == 0 ? "" : ",").append(q(f.format(n)));
                out.append("], \"one\": ").append(q(f.format(1)));
                out.append(", \"m\": {").append(q(f.format(1000))).append(": 1000, ").append(q(f.format(100000))).append(": 100000, ").append(q(f.format(1000000))).append(": 1000000}");
                out.append(", \"p\": ").append(q(f.format(2.5))).append(", \"two\": ").append(q(f.format(2))).append(", \"five\": ").append(q(f.format(5))).append("}");
            }
            out.append(li < langs.length - 1 ? ",\n" : "\n");
        }
        out.append("}\n");
        Files.writeString(Path.of(a[0]), out.toString());
    }
}
