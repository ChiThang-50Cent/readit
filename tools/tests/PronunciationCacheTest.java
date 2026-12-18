package vn.readit;
import java.util.Map;
public class PronunciationCacheTest {
    static long key(String text, Map<String,String> entries) {
        return AudioStore.pronunciationKey(text,new Pronunciation(entries).apply(text));
    }
    public static void main(String[] args) {
        String hit = "Guy and Guyle walked.";
        String miss = "A guy and Guyle walked.";
        var a=Map.of("Guy","Gai");
        var b=Map.of("Guy","Gai", "Rimuru","Ri-mu-ru");
        var c=Map.of("Guy","Gui");
        if(key(hit,a)==key(hit,c)||key(hit,a)!=key(hit,b)||key(miss,a)!=key(miss,b)||key(miss,a)!=Passages.revision("")||key(hit,a)==key(hit,Map.of()))
            throw new AssertionError("sentence-local cache hash invariant");
        System.out.println("PASS: changed sentence only, no unrelated cache misses, legacy empty lexicon key preserved.");
    }
}
