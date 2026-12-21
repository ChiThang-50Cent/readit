package vn.readit;

/** Desktop regression for Book's strict same-site rules used by nextUrl and image fetches. */
public final class BookSiteTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        check(Book.sameSite("example.com", "example.com"), "exact host");
        check(Book.sameSite("EXAMPLE.COM.", "example.com"), "host normalization");
        check(Book.sameSite("example.com", "www.example.com"), "target subdomain of exact source");
        check(Book.sameSite("www.example.com", "sub.www.example.com"), "deeper target subdomain");

        // Unknown suffixes never guess the last two labels; unrelated tenants stay distinct.
        check(!Book.sameSite("www.example.com", "example.com"),
                "unknown suffix must not trust last two labels (parent)");
        check(!Book.sameSite("a.example.com", "b.example.com"),
                "unknown suffix must not trust last two labels (siblings)");
        check(!Book.sameSite("sub.example.com", "example.com"),
                "unknown-suffix subdomain fallback is directional");
        check(!Book.sameSite("alice.tenant.example.com", "bob.tenant.example.com"),
                "unlisted public suffix cannot group tenants");
        check(!Book.sameSite("alice.s3.amazonaws.com", "bob.s3.amazonaws.com"),
                "known private suffix separates tenants");
        check(Book.sameSite("alice.s3.amazonaws.com", "cdn.alice.s3.amazonaws.com"),
                "exact source subdomain still allowed under known private suffix");

        // Known multi-label suffixes still share one registrable domain.
        check(Book.sameSite("tensurafan.github.io", "read.tensurafan.github.io"),
                "subdomain of known suffix");
        check(Book.sameSite("www.example.co.uk", "example.co.uk"), "known co.uk registrable");
        check(!Book.sameSite("a.github.io", "b.github.io"), "different github.io tenants");
        check(!Book.sameSite("example.co.uk", "other.co.uk"), "different co.uk registrable domains");
        check(Book.sameSite("b.a.github.io", "a.github.io"),
                "known suffix shares the registrable domain in both directions");

        check(!Book.sameSite("example.com", null), "null target");
        check(!Book.sameSite(null, "example.com"), "null source");
        check(!Book.allowedNextUrl("https://example.com/a", "http://example.com/b"),
                "cleartext nextUrl rejected");
        check(!Book.allowedNextUrl("http://example.com/a", "https://example.com/b"),
                "cleartext source rejected");
        System.out.println("BookSiteTest: ALL PASS");
    }
}
