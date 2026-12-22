package vn.readit;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Key;
import java.security.KeyStoreSpi;
import java.security.Provider;
import java.security.Security;
import java.security.cert.Certificate;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;

import javax.crypto.spec.SecretKeySpec;

/**
 * Translates one sample with the app's real Translator and Gemini client, the way a download does:
 * chapter by chapter, window by window. Arguments: sample file, result file. Key: GEMINI_API_KEY.
 */
public final class AppRun {
    /** In-memory stand-in for the Android Keystore, holding one throwaway key. */
    public static final class MemoryKeyStore extends KeyStoreSpi {
        private static final Key KEY = new SecretKeySpec(new java.security.SecureRandom().generateSeed(32), "AES");

        @Override public Key engineGetKey(String alias, char[] password) { return KEY; }
        @Override public boolean engineContainsAlias(String alias) { return true; }
        @Override public void engineLoad(InputStream in, char[] password) {}
        @Override public Certificate[] engineGetCertificateChain(String alias) { return null; }
        @Override public Certificate engineGetCertificate(String alias) { return null; }
        @Override public Date engineGetCreationDate(String alias) { return null; }
        @Override public void engineSetKeyEntry(String alias, Key key, char[] password, Certificate[] chain) {}
        @Override public void engineSetKeyEntry(String alias, byte[] key, Certificate[] chain) {}
        @Override public void engineSetCertificateEntry(String alias, Certificate certificate) {}
        @Override public void engineDeleteEntry(String alias) {}
        @Override public Enumeration<String> engineAliases() { return Collections.emptyEnumeration(); }
        @Override public int engineSize() { return 1; }
        @Override public boolean engineIsKeyEntry(String alias) { return true; }
        @Override public boolean engineIsCertificateEntry(String alias) { return false; }
        @Override public String engineGetCertificateAlias(Certificate certificate) { return null; }
        @Override public void engineStore(OutputStream out, char[] password) {}
    }

    public static void main(String[] args) throws Exception {
        Provider provider = new Provider("AndroidKeyStore", "1", "desktop") {};
        provider.put("KeyStore.AndroidKeyStore", MemoryKeyStore.class.getName());
        Security.addProvider(provider);

        Context context = new Context();
        Gemini gemini = new Gemini(context);
        gemini.save(System.getenv("GEMINI_API_KEY"));
        Library library = new Library();
        Translator translator = new Translator(context, library, gemini);
        Library.BookRow book = new Library.BookRow();
        JSONArray passages = new JSONArray(), calls = new JSONArray();
        Library.ChapterRow previous = null;
        String[] parts = Files.readString(Path.of(args[0])).split("\n=====\n");
        for (int part = 0; part < parts.length; part++) {
            Library.ChapterRow chapter = new Library.ChapterRow();
            chapter.id = part + 1;
            chapter.sourceRevision = Passages.sha256(parts[part]);
            library.chapterText(chapter, parts[part]);
            library.previousChapter(chapter, previous);
            previous = chapter;
            List<String> sources = translator.passages(chapter);
            for (int i = 0; i < sources.size(); i++) {
                String text = translator.existing(book, chapter, i);
                if (text == null) {
                    int first = library.usage.size();
                    long started = System.nanoTime();
                    try {
                        text = translator.translateWindow(book, chapter, i, null);
                    } catch (Translator.PassagesException e) {
                        // What a reader does with an overloaded service: press retry.
                        if (!ErrorCodes.E106.equals(e.code)) throw e;
                        for (int retry = 0; text == null; retry++) {
                            Thread.sleep(10_000);
                            try {
                                text = translator.retranslate(book, chapter, i, null);
                            } catch (Translator.PassagesException again) {
                                if (retry == 5) throw again;
                            }
                        }
                    }
                    double seconds = (System.nanoTime() - started) / 1e9;
                    for (int[] usage : library.usage.subList(first, library.usage.size()))
                        calls.put(new JSONObject().put("kind", "translate").put("part", part).put("seconds", seconds)
                                .put("input", usage[0]).put("output", usage[1]).put("thinking", usage[2]));
                }
                passages.put(new JSONObject().put("part", part).put("index", i).put("source", sources.get(i))
                        .put("paragraphs", new JSONArray(Passages.paragraphs(sources.get(i))))
                        .put("translation", new JSONArray(Passages.paragraphs(text))));
            }
        }
        Files.writeString(Path.of(args[1]), new JSONObject().put("passages", passages).put("calls", calls).toString(1));
    }
}
