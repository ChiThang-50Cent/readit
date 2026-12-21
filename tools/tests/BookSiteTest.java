package vn.readit;

/** Desktop regression for Book's nextUrl same-site rules (no eTLD+1 / public-suffix guessing). */
public final class BookSiteTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        check(Book.sameSite("example.com", "example.com"), "exact host");
        check(Book.sameSite("EXAMPLE.COM.", "example.com"), "host normalization");

        // Target subdomains of the exact source host are allowed.
        check(Book.sameSite("example.com", "www.example.com"), "target subdomain of exact source");
        check(Book.sameSite("example.com", "deep.sub.example.com"), "deep target subdomain");
        check(Book.sameSite("www.example.com", "sub.www.example.com"),
                "target subdomain of exact host with www");
        check(Book.sameSite("tensurafan.github.io", "read.tensurafan.github.io"),
                "subdomain of exact non-suffix host");

        // Only a single leading "www." on either side is equivalent.
        check(Book.sameSite("www.example.com", "example.com"), "source www stripped");
        check(Book.sameSite("example.com", "www.example.com"), "target www stripped");
        check(Book.sameSite("www.example.co.uk", "example.co.uk"), "www equivalence under ccTLD");
        check(!Book.sameSite("www.example.com", "sub.example.com"),
                "www host is not equivalent to an unrelated sibling");

        // No eTLD+1 guessing: unrelated hosts/tenants never collapse to last two labels.
        check(!Book.sameSite("www.example.com", "other.example.com"),
                "sibling under .com rejected");
        check(!Book.sameSite("a.example.com", "b.example.com"),
                "sibling subdomains under unlisted suffix rejected");
        check(!Book.sameSite("a.somehost.com.vn", "b.somehost.com.vn"),
                "sibling tenants under multi-tenant host rejected");
        check(!Book.sameSite("alice.s3.amazonaws.com", "bob.s3.amazonaws.com"),
                "sibling tenants under private suffix rejected");
        check(!Book.sameSite("a.github.io", "b.github.io"), "different github.io tenants");
        check(!Book.sameSite("example.co.uk", "other.co.uk"), "different co.uk sites");
        check(!Book.sameSite("sub.example.com", "example.com"),
                "subdomain fallback is directional");
        check(!Book.sameSite("read.tensurafan.github.io", "tensurafan.github.io"),
                "parent host rejected (directional)");

        check(!Book.allowedNextUrl("https://example.com/a", "http://example.com/b"),
                "cleartext nextUrl rejected");
        check(!Book.allowedNextUrl("http://example.com/a", "https://example.com/b"),
                "cleartext source rejected");
        check(!Book.sameSite("example.com", null), "null target");
        check(!Book.sameSite(null, "example.com"), "null source");
        System.out.println("BookSiteTest: ALL PASS");
    }
}
