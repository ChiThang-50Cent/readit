package vn.readit;

import android.content.Context;
import android.net.Uri;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Installs, updates and removes narration models. Packs live under
 * {@code filesDir/models/<packId>/<version>/} and are published atomically after every
 * file has been verified. An {@link Engine} opened here is owned by the store; opening a
 * different voice closes the previous engine.
 */
final class ModelStore {
    interface Progress {
        void update(long done, long total);
    }

    /** A download that the user cancelled. */
    static final class Cancelled extends IOException {
        Cancelled() { super("Model download cancelled"); }
    }

    static final class Pack {
        final String id, name, version, kind, engine, arch, license, description, manifestUrl;
        final long sizeBytes;
        final List<String> requires;
        final boolean installed, updatable, thirdParty;
        final JSONObject manifest;
        final File zip;

        Pack(JSONObject json, String manifestUrl, File zip, boolean installed, boolean updatable) throws IOException {
            this(json, manifestUrl, zip, installed, updatable, json.optBoolean("thirdParty", false));
        }

        Pack(JSONObject json, String manifestUrl, File zip, boolean installed, boolean updatable,
             boolean thirdParty) throws IOException {
            try {
                if (json.getInt("schemaVersion") != 1) throw invalid("Unsupported pack manifest version");
                id = safePart(json.getString("id"));
                version = safePart(json.getString("version"));
                name = json.getString("name");
                kind = json.getString("kind");
                engine = json.getString("engine");
                arch = json.getString("arch");
                license = json.getString("license");
                description = json.optString("description", "");
                if (!kind.equals("engine") && !kind.equals("voice") && !kind.equals("codec"))
                    throw invalid("Unknown pack kind: " + kind);
                if (!engine.equals("nano") && !engine.equals("turbo"))
                    throw invalid("Unknown engine: " + engine);
                sizeBytes = json.getLong("sizeBytes");
                if (sizeBytes < 0 || sizeBytes > MAX_PACK) throw invalid("Pack is too large");
                requires = new ArrayList<>();
                JSONArray deps = json.optJSONArray("requires");
                if (deps != null) for (int i = 0; i < deps.length(); i++) {
                    String dep = deps.getString(i);
                    int at = dep.indexOf('@');
                    if (at < 1) throw invalid("Invalid dependency: " + dep);
                    safePart(dep.substring(0, at));
                    safePart(dep.substring(at + 1));
                    requires.add(dep);
                }
                JSONArray files = json.getJSONArray("files");
                if (files.length() == 0 || files.length() > 1000) throw invalid("Invalid pack file list");
                Set<String> paths = new HashSet<>();
                long total = 0;
                for (int i = 0; i < files.length(); i++) {
                    JSONObject file = files.getJSONObject(i);
                    String path = safePath(file.getString("path"));
                    if (path.equals("manifest.json") || !paths.add(path))
                        throw invalid("Duplicate or reserved pack path: " + path);
                    long size = file.getLong("size");
                    if (size < 0 || size > MAX_PACK || total > MAX_PACK - size)
                        throw invalid("Pack is too large");
                    total += size;
                    if (!file.getString("sha256").matches("[a-fA-F0-9]{64}"))
                        throw invalid("Invalid SHA-256 for " + path);
                    file.getString("url");
                }
                if (total != sizeBytes) throw invalid("Pack size does not match its file list");
                this.manifest = json;
                this.manifestUrl = manifestUrl;
                this.zip = zip;
                this.installed = installed;
                this.updatable = updatable;
                this.thirdParty = thirdParty;
            } catch (JSONException e) {
                throw new ErrorCodes.Failure(ErrorCodes.E205, ErrorCodes.message(ErrorCodes.E205), e);
            }
        }

        String downloadHosts() {
            java.util.LinkedHashSet<String> hosts = new java.util.LinkedHashSet<>();
            addHost(hosts, manifestUrl);
            try {
                JSONArray files = manifest.getJSONArray("files");
                for (int i = 0; i < files.length(); i++) {
                    addHost(hosts, files.getJSONObject(i).optString("url", ""));
                }
            } catch (JSONException ignored) {
                // Already validated when the pack was loaded.
            }
            return String.join(", ", hosts);
        }

        private static void addHost(Set<String> hosts, String url) {
            if (url == null || url.isEmpty()) return;
            try {
                String host = new java.net.URI(url).getHost();
                if (host != null && !host.isEmpty()) hosts.add(host);
            } catch (java.net.URISyntaxException ignored) {
                // A bad URL is rejected at download time.
            }
        }

        private static ErrorCodes.Failure invalid(String message) {
            return new ErrorCodes.Failure(ErrorCodes.E205, message);
        }
    }

    private static final long MAX_PACK = 4L * 1024 * 1024 * 1024;
    private static final int MAX_MANIFEST = 2 * 1024 * 1024;
    /** The only codec version the bundled dynamic-cache graph was made from. */
    private static final String DYNAMIC_CODEC_VERSION = "ceff0d0749bfb3fa2d61149794ec6feef0d1e1ae";

    private final Context context;
    private final File root;
    private Engine active;
    private String activeKey;
    private Set<String> activePacks = Collections.emptySet();
    /** Users (playback or an explicit download) that are currently using {@link #active}. */
    private int leases;
    private final VoiceCache<Voice> voiceCache = new VoiceCache<>();
    private volatile Runnable voicesInvalidated;

    ModelStore(Context context) {
        this.context = context.getApplicationContext();
        this.root = new File(this.context.getFilesDir(), "models");
        cleanupTempArchives();
    }

    // ---------------------------------------------------------------- validation

    private static String safePart(String value) throws IOException {
        if (!value.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}") || value.equals(".") || value.equals(".."))
            throw invalid("Invalid pack identifier: " + value);
        return value;
    }

    private static String safePath(String value) throws IOException {
        if (value.isEmpty() || value.startsWith("/") || value.contains("\\") || value.indexOf('\0') >= 0)
            throw invalid("Unsafe pack path: " + value);
        for (String part : value.split("/", -1))
            if (part.isEmpty() || part.equals(".") || part.equals(".."))
                throw invalid("Unsafe pack path: " + value);
        return value;
    }

    private static ErrorCodes.Failure invalid(String message) {
        return new ErrorCodes.Failure(ErrorCodes.E205, message);
    }

    private static ErrorCodes.Failure fetchFailure(String message) {
        return new ErrorCodes.Failure(ErrorCodes.E301, message);
    }

    private static ErrorCodes.Failure verifyFailure(String message) {
        return new ErrorCodes.Failure(ErrorCodes.E206, message);
    }

    private static ErrorCodes.Failure storageFailure(String message) {
        return new ErrorCodes.Failure(ErrorCodes.E303, message);
    }

    private void cleanupTempArchives() {
        File[] files = context.getCacheDir().listFiles();
        if (files == null) return;
        for (File file : files) {
            String name = file.getName();
            if (file.isFile() && name.startsWith("model-") && name.endsWith(".zip")) file.delete();
        }
    }

    private static byte[] readLimited(InputStream in, long limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[32768];
        long total = 0;
        for (int n; (n = in.read(buffer)) != -1; ) {
            total += n;
            if (total > limit) throw new IOException("File exceeds the permitted size");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static JSONObject json(byte[] bytes) throws IOException {
        try {
            return new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        } catch (JSONException e) {
            throw new ErrorCodes.Failure(ErrorCodes.E205, ErrorCodes.message(ErrorCodes.E205), e);
        }
    }

    private static HttpURLConnection connect(String url) throws IOException {
        return connect(url, 0);
    }

    private static HttpURLConnection connect(String url, long rangeStart) throws IOException {
        String current = url;
        for (int hop = 0; hop <= 8; hop++) {
            String safe = Book.requirePublicHttps(current);
            HttpURLConnection connection = (HttpURLConnection) new URL(safe).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "ReadIt/1.0");
            if (rangeStart > 0) connection.setRequestProperty("Range", "bytes=" + rangeStart + "-");
            int status = connection.getResponseCode();
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (location == null || location.trim().isEmpty() || hop == 8)
                    throw fetchFailure("Invalid model download redirect");
                current = Book.resolvePublicHttps(current, location);
                continue;
            }
            return connection;
        }
        throw fetchFailure("Too many model download redirects");
    }

    // ------------------------------------------------------------------ catalog

    private Pack fromUrl(String url, boolean thirdParty) throws IOException {
        HttpURLConnection connection = connect(url);
        try {
            int status = connection.getResponseCode();
            if (status != 200) throw fetchFailure("Could not fetch manifest: HTTP " + status);
            try (InputStream in = connection.getInputStream()) {
                return new Pack(json(readLimited(in, MAX_MANIFEST)), url, null, false, false, thirdParty);
            }
        } finally {
            connection.disconnect();
        }
    }

    /** Catalog entries are either full manifests, manifest URLs, or manifests with a manifestUrl. */
    List<Pack> catalog() throws IOException {
        List<Pack> out = new ArrayList<>();
        List<Pack> present = installed();
        try (InputStream in = context.getAssets().open("catalog.json")) {
            JSONArray array = new JSONArray(new String(readLimited(in, MAX_MANIFEST), StandardCharsets.UTF_8));
            for (int i = 0; i < array.length(); i++) {
                Object entry = array.get(i);
                Pack pack;
                if (entry instanceof String) {
                    pack = fromUrl((String) entry, false);
                } else {
                    JSONObject manifest = (JSONObject) entry;
                    String manifestUrl = manifest.optString("manifestUrl", "");
                    pack = manifestUrl.isEmpty()
                            ? new Pack(manifest, null, null, false, false, false)
                            : fromUrl(manifestUrl, false);
                }
                boolean any = false, same = false;
                for (Pack installed : present) {
                    if (!installed.id.equals(pack.id)) continue;
                    any = true;
                    same |= installed.version.equals(pack.version);
                }
                out.add(new Pack(pack.manifest, pack.manifestUrl, null, same, any && !same, false));
            }
        } catch (JSONException e) {
            throw new ErrorCodes.Failure(ErrorCodes.E205, ErrorCodes.message(ErrorCodes.E205), e);
        }
        return out;
    }

    /** Every installed version, newest installation first. */
    List<Pack> installed() {
        List<Pack> result = new ArrayList<>();
        File[] ids = root.listFiles();
        if (ids == null) return result;
        for (File id : ids) {
            File[] versions = id.listFiles();
            if (versions == null) continue;
            for (File dir : versions) {
                if (!dir.isDirectory() || dir.getName().endsWith(".partial")) continue;
                File manifestFile = new File(dir, "manifest.json");
                if (!manifestFile.isFile()) continue;
                try (InputStream in = new FileInputStream(manifestFile)) {
                    JSONObject manifest = json(readLimited(in, MAX_MANIFEST));
                    Pack pack = new Pack(manifest, manifest.optString("manifestUrl", null), null, true, false,
                            manifest.optBoolean("thirdParty", false));
                    if (pack.id.equals(id.getName()) && pack.version.equals(dir.getName())) result.add(pack);
                } catch (IOException ignored) {
                    // An interrupted or corrupt installation is not usable.
                }
            }
        }
        result.sort(Comparator.comparingLong((Pack p) -> directory(p).lastModified()).reversed());
        return result;
    }

    private File directory(Pack pack) {
        return new File(new File(root, pack.id), pack.version);
    }

    private Pack find(String id, String version) {
        for (Pack pack : installed())
            if (pack.id.equals(id) && (version == null || pack.version.equals(version))) return pack;
        return null;
    }

    // ------------------------------------------------------------------ install

    synchronized void install(Pack pack, Progress progress, BooleanSupplier cancelled) throws IOException {
        install(pack, progress, cancelled, new HashSet<>());
    }

    private void install(Pack pack, Progress progress, BooleanSupplier cancelled, Set<String> visiting) throws IOException {
        String key = pack.id + "@" + pack.version;
        boolean added = false;
        try {
            validateThirdParty(pack);
            if (find(pack.id, pack.version) != null) return;
            if (!visiting.add(key)) throw invalid("Circular model dependency: " + key);
            added = true;
            for (String dependency : pack.requires) {
                int at = dependency.indexOf('@');
                Pack dep = find(dependency.substring(0, at), dependency.substring(at + 1));
                if (dep == null) {
                    for (Pack candidate : catalog())
                        if ((candidate.id + "@" + candidate.version).equals(dependency)) {
                            dep = candidate;
                            break;
                        }
                    if (dep == null)
                        throw new ErrorCodes.Failure(ErrorCodes.E201, ErrorCodes.message(ErrorCodes.E201));
                    install(dep, progress, cancelled, visiting);
                }
            }
            if (pack.zip != null) {
                installZip(pack.zip, pack, progress);
                return;
            }
            File target = directory(pack), partial = new File(target.getParentFile(), pack.version + ".partial");
            // Keep an existing .partial directory so an interrupted download can resume.
            if (!partial.mkdirs() && !partial.isDirectory())
                throw storageFailure("Cannot create model download directory");
            long done = 0;
            JSONArray files = pack.manifest.getJSONArray("files");
            for (int i = 0; i < files.length(); i++) {
                JSONObject file = files.getJSONObject(i);
                File destination = new File(partial, safePath(file.getString("path")));
                download(file, destination, done, pack.sizeBytes, progress, cancelled);
                done += file.getLong("size");
            }
            publish(pack, partial, target);
        } catch (JSONException e) {
            throw new ErrorCodes.Failure(ErrorCodes.E205, ErrorCodes.message(ErrorCodes.E205), e);
        } finally {
            if (added) visiting.remove(key);
            if (pack.zip != null) pack.zip.delete();
        }
    }

    private void download(JSONObject file, File destination, long done, long total,
                          Progress progress, BooleanSupplier cancelled) throws IOException, JSONException {
        long size = file.getLong("size");
        File parent = destination.getParentFile();
        if (!parent.mkdirs() && !parent.isDirectory()) throw storageFailure("Cannot create model directory");
        if (destination.isFile() && destination.length() == size) {
            try {
                verify(destination, size, file.getString("sha256"));
                if (progress != null) progress.update(done + size, total);
                return;
            } catch (IOException corrupt) {
                if (!destination.delete()) throw corrupt;
            }
        }
        long start = destination.isFile() ? destination.length() : 0;
        if (start > size) {
            if (!destination.delete()) throw storageFailure("Cannot restart model download");
            start = 0;
        }
        HttpURLConnection connection = connect(file.getString("url"), start);
        try {
            int status = connection.getResponseCode();
            if (status == 200) {
                start = 0;
            } else if (status != 206 || start == 0
                    || !Objects.equals(connection.getHeaderField("Content-Range"),
                    "bytes " + start + "-" + (size - 1) + "/" + size)) {
                throw verifyFailure("Server did not provide the requested download range (HTTP " + status + ")");
            }
            try (InputStream in = connection.getInputStream();
                 OutputStream out = new FileOutputStream(destination, start > 0)) {
                byte[] buffer = new byte[65536];
                long count = start;
                for (int n; (n = in.read(buffer)) != -1; ) {
                    if (cancelled != null && cancelled.getAsBoolean()) throw new Cancelled();
                    count += n;
                    if (count > size) throw verifyFailure("Downloaded file is larger than expected");
                    out.write(buffer, 0, n);
                    if (progress != null) progress.update(done + count, total);
                }
            }
        } finally {
            connection.disconnect();
        }
        try {
            verify(destination, size, file.getString("sha256"));
        } catch (IOException e) {
            if (destination.length() >= size) destination.delete();
            throw e;
        }
    }

    private static void verify(File file, long size, String expected) throws IOException {
        if (file.length() != size) throw verifyFailure("Incomplete model file: " + file.getName());
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new FileInputStream(file)) {
                byte[] buffer = new byte[65536];
                for (int n; (n = in.read(buffer)) != -1; ) digest.update(buffer, 0, n);
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
            if (!hex.toString().equalsIgnoreCase(expected))
                throw verifyFailure("SHA-256 mismatch for " + file.getName());
        } catch (NoSuchAlgorithmException e) {
            throw new ErrorCodes.Failure(ErrorCodes.E206, ErrorCodes.message(ErrorCodes.E206), e);
        }
    }

    private void publish(Pack pack, File partial, File target) throws IOException {
        try {
            JSONObject manifest = new JSONObject(pack.manifest.toString());
            if (pack.manifestUrl != null) manifest.put("manifestUrl", pack.manifestUrl);
            if (pack.thirdParty) manifest.put("thirdParty", true);
            try (OutputStream out = new FileOutputStream(new File(partial, "manifest.json"))) {
                out.write(manifest.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (JSONException e) {
            throw new ErrorCodes.Failure(ErrorCodes.E303, ErrorCodes.message(ErrorCodes.E303), e);
        }
        if (target.exists()) throw invalid("Model version is already installed");
        try {
            Files.move(partial.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new ErrorCodes.Failure(ErrorCodes.E303, ErrorCodes.message(ErrorCodes.E303), e);
        }
        target.setLastModified(System.currentTimeMillis());
        invalidateVoices();
    }

    /** Third-party packs may not reuse an id from the bundled official catalog. */
    private void validateThirdParty(Pack pack) throws IOException {
        if (!pack.thirdParty) return;
        if (catalogIds().contains(pack.id))
            throw invalid("Pack id is reserved by the built-in catalog: " + pack.id);
    }

    private Set<String> catalogIds() throws IOException {
        Set<String> ids = new HashSet<>();
        try (InputStream in = context.getAssets().open("catalog.json")) {
            JSONArray array = new JSONArray(new String(readLimited(in, MAX_MANIFEST), StandardCharsets.UTF_8));
            for (int i = 0; i < array.length(); i++) {
                Object entry = array.get(i);
                if (!(entry instanceof JSONObject)) continue;
                String id = ((JSONObject) entry).optString("id", "");
                if (!id.isEmpty()) ids.add(id);
            }
        } catch (JSONException e) {
            throw new ErrorCodes.Failure(ErrorCodes.E205, ErrorCodes.message(ErrorCodes.E205), e);
        }
        return ids;
    }

    // -------------------------------------------------------------- links and zips

    /** Accepts a manifest URL, or a zip URL containing a manifest at its root. */
    Pack addFromUrl(String url) throws IOException {
        return inspectUrl(url);
    }

    /** Fetches a remote pack manifest (or zip archive) without installing it. */
    Pack inspectUrl(String url) throws IOException {
        String clean = url.toLowerCase(Locale.ROOT).split("\\?", 2)[0];
        if (!clean.endsWith(".zip")) {
            Pack pack = fromUrl(url, true);
            validateThirdParty(pack);
            return pack;
        }
        File temp = null;
        HttpURLConnection connection = null;
        boolean keep = false;
        try {
            temp = File.createTempFile("model-", ".zip", context.getCacheDir());
            connection = connect(url);
            int status = connection.getResponseCode();
            if (status != 200) throw fetchFailure("Could not download model archive: HTTP " + status);
            try (InputStream in = connection.getInputStream(); OutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[65536];
                long total = 0;
                for (int n; (n = in.read(buffer)) != -1; ) {
                    total += n;
                    if (total > MAX_PACK) throw invalid("Model archive is too large");
                    out.write(buffer, 0, n);
                }
            }
            Pack parsed = readZipManifest(temp);
            Pack pack = new Pack(parsed.manifest, url, temp, false, false, true);
            validateThirdParty(pack);
            keep = true;
            return pack;
        } finally {
            if (connection != null) connection.disconnect();
            if (!keep && temp != null) temp.delete();
        }
    }

    Pack importZip(Uri uri, Progress progress) throws IOException {
        Pack pack = inspectZip(uri);
        try {
            install(pack, progress, () -> false);
            return find(pack.id, pack.version);
        } finally {
            discard(pack);
        }
    }

    /** Copies and parses a local model zip without installing it. */
    Pack inspectZip(Uri uri) throws IOException {
        File temp = null;
        boolean keep = false;
        try {
            temp = File.createTempFile("model-import-", ".zip", context.getCacheDir());
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(temp)) {
                if (in == null) throw invalid("Cannot open model archive");
                byte[] buffer = new byte[65536];
                long total = 0;
                for (int n; (n = in.read(buffer)) != -1; ) {
                    total += n;
                    if (total > MAX_PACK) throw invalid("Model archive is too large");
                    out.write(buffer, 0, n);
                }
            }
            Pack parsed = readZipManifest(temp);
            Pack pack = new Pack(parsed.manifest, null, temp, false, false, true);
            validateThirdParty(pack);
            keep = true;
            return pack;
        } finally {
            if (!keep && temp != null) temp.delete();
        }
    }

    void discard(Pack pack) {
        if (pack != null && pack.zip != null) pack.zip.delete();
    }

    /** Reads manifest.json from the archive root or from one shared top-level folder. */
    private Pack readZipManifest(File zip) throws IOException {
        String prefix = zipPrefix(zip);
        try (ZipInputStream in = new ZipInputStream(new FileInputStream(zip))) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                String name = entry.getName();
                if (!prefix.isEmpty()) {
                    if (!name.startsWith(prefix)) continue;
                    name = name.substring(prefix.length());
                }
                if (name.equals("manifest.json"))
                    return new Pack(json(readLimited(in, MAX_MANIFEST)), null, zip, false, false);
            }
        }
        throw invalid("Model archive has no manifest.json");
    }

    /** Returns the common "folder/" prefix, or "" when manifest.json is at the root. */
    private static String zipPrefix(File zip) throws IOException {
        String found = null;
        try (ZipInputStream in = new ZipInputStream(new FileInputStream(zip))) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                String name = entry.getName();
                if (entry.isDirectory()) continue;
                safePath(name);
                if (name.equals("manifest.json")) return "";
                int slash = name.lastIndexOf('/');
                if (slash > 0 && name.substring(slash + 1).equals("manifest.json")) {
                    String prefix = name.substring(0, slash + 1);
                    if (found != null && !found.equals(prefix))
                        throw invalid("Model archive has more than one manifest.json");
                    found = prefix;
                }
            }
        }
        if (found == null) throw invalid("Model archive has no manifest.json");
        return found;
    }

    private void installZip(File zip, Pack pack, Progress progress) throws IOException {
        String prefix = zipPrefix(zip);
        File target = directory(pack), partial = new File(target.getParentFile(), pack.version + ".partial");
        remove(partial);
        if (!partial.mkdirs()) throw storageFailure("Cannot create model import directory");
        try {
            Map<String, JSONObject> expected = new HashMap<>();
            JSONArray files = pack.manifest.getJSONArray("files");
            for (int i = 0; i < files.length(); i++) {
                JSONObject file = files.getJSONObject(i);
                expected.put(file.getString("path"), file);
            }
            Set<String> seen = new HashSet<>();
            long done = 0;
            try (ZipInputStream in = new ZipInputStream(new FileInputStream(zip))) {
                for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                    String path = entry.getName();
                    if (!prefix.isEmpty()) {
                        if (!path.startsWith(prefix)) continue;
                        path = path.substring(prefix.length());
                    }
                    if (path.isEmpty()) continue;
                    if (entry.isDirectory()) {
                        safePath(path.endsWith("/") ? path.substring(0, path.length() - 1) : path);
                        continue;
                    }
                    safePath(path);
                    if (!seen.add(path)) throw invalid("Duplicate file in model archive: " + path);
                    if (path.equals("manifest.json")) {
                        readLimited(in, MAX_MANIFEST);
                        continue;
                    }
                    JSONObject file = expected.get(path);
                    if (file == null) throw invalid("Unexpected file in model archive: " + path);
                    File destination = new File(partial, path);
                    File parent = destination.getParentFile();
                    if (!parent.mkdirs() && !parent.isDirectory())
                        throw storageFailure("Cannot create model directory");
                    long size = file.getLong("size"), count = 0;
                    try (OutputStream out = new FileOutputStream(destination)) {
                        byte[] buffer = new byte[65536];
                        for (int n; (n = in.read(buffer)) != -1; ) {
                            count += n;
                            if (count > size) throw invalid("Model archive file is too large: " + path);
                            out.write(buffer, 0, n);
                            if (progress != null) progress.update(done + count, pack.sizeBytes);
                        }
                    }
                    verify(destination, size, file.getString("sha256"));
                    done += count;
                }
            }
            if (!seen.containsAll(expected.keySet()))
                throw invalid("Model archive is missing required files");
            publish(pack, partial, target);
        } catch (JSONException e) {
            throw new ErrorCodes.Failure(ErrorCodes.E205, ErrorCodes.message(ErrorCodes.E205), e);
        } catch (IOException e) {
            try {
                remove(partial);
            } catch (IOException ignored) {
                // Keep the original failure.
            }
            throw e;
        } finally {
            if (zip.getAbsolutePath().startsWith(context.getCacheDir().getAbsolutePath() + File.separator))
                zip.delete();
        }
    }

    // ------------------------------------------------------------------- delete

    synchronized void delete(String packId) throws IOException {
        safePart(packId);
        if (active != null && activePacks.contains(packId))
            throw new ErrorCodes.Failure(ErrorCodes.E207, ErrorCodes.message(ErrorCodes.E207));
        for (Pack pack : installed())
            for (String dependency : pack.requires)
                if (dependency.startsWith(packId + "@") && !pack.id.equals(packId))
                    throw new ErrorCodes.Failure(ErrorCodes.E207, ErrorCodes.message(ErrorCodes.E207));
        try {
            remove(new File(root, packId));
        } finally {
            invalidateVoices();
        }
    }

    /** Wires a service-level background refresh that runs whenever installed packs change. */
    void setVoicesInvalidatedListener(Runnable listener) {
        voicesInvalidated = listener;
    }

    private void invalidateVoices() {
        voiceCache.invalidate();
        Runnable listener = voicesInvalidated;
        if (listener != null) {
            try {
                listener.run();
            } catch (RuntimeException ignored) {
                // Warming is best-effort; the next background lookup will load it.
            }
        }
    }

    private static void remove(File file) throws IOException {
        if (!file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children == null) throw storageFailure("Cannot read model directory");
            for (File child : children) remove(child);
        }
        if (!file.delete()) throw storageFailure("Cannot remove " + file.getName());
    }

    long sizeOnDisk(String packId) {
        try {
            return size(new File(root, safePart(packId)));
        } catch (IOException e) {
            return 0;
        }
    }

    private static long size(File file) {
        if (!file.isDirectory()) return file.length();
        long total = 0;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) total += size(child);
        return total;
    }

    // ------------------------------------------------------------------- voices

    /** Newest installed version of every pack id. */
    private List<Pack> latest() {
        LinkedHashMap<String, Pack> result = new LinkedHashMap<>();
        for (Pack pack : installed()) result.putIfAbsent(pack.id, pack);
        return new ArrayList<>(result.values());
    }

    List<Voice> voices() {
        if (Looper.myLooper() == Looper.getMainLooper()) return voiceCache.peek();
        return voiceCache.get(this::loadVoices);
    }

    private List<Voice> loadVoices() {
        List<Voice> result = new ArrayList<>();
        List<Pack> packs = latest();
        for (Pack pack : packs) {
            if (pack.kind.equals("codec")) continue;
            Pack engine = pack.kind.equals("engine") ? pack : chooseEngine(packs, pack);
            if (engine == null) continue;
            File voices = new File(directory(pack), "voices.json");
            if (!voices.isFile()) continue;
            try (InputStream in = new FileInputStream(voices)) {
                JSONObject presets = json(readLimited(in, MAX_MANIFEST * 20)).getJSONObject("presets");
                Iterator<String> keys = presets.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    JSONObject preset = presets.getJSONObject(key);
                    result.add(new Voice(pack.id + "/" + key, key,
                            preset.optString("description", ""), engine.id));
                }
            } catch (IOException | JSONException ignored) {
                // A broken voice file cannot supply presets.
            }
        }
        return result;
    }

    /** Official packs never attach to a third-party engine; third-party voices prefer official engines. */
    private static Pack chooseEngine(List<Pack> packs, Pack voice) {
        Pack fallback = null;
        for (Pack candidate : packs) {
            if (!candidate.kind.equals("engine") || !candidate.arch.equals(voice.arch)) continue;
            if (!candidate.thirdParty) return candidate;
            if (fallback == null) fallback = candidate;
        }
        return voice.thirdParty ? fallback : null;
    }

    /** Bundled codec graph with growing caches, or null when the pack must use its own graph. */
    private byte[] dynamicCodecGraph(Pack codec) throws IOException {
        if (!codec.id.equals("moss-codec-nano") || !codec.version.equals(DYNAMIC_CODEC_VERSION)) return null;
        try (InputStream in = new GZIPInputStream(context.getAssets().open(
                "moss-codec-nano-" + DYNAMIC_CODEC_VERSION + "-dynamic.onnx.gz"))) {
            return readLimited(in, 1 << 20);
        }
    }

    synchronized boolean isOpen(Engine engine) {
        return engine != null && engine == active;
    }

    Pack enginePack(String voiceId) throws IOException {
        int slash = voiceId.indexOf('/');
        if (slash < 1)
            throw new ErrorCodes.Failure(ErrorCodes.E201, "Voice not installed: " + voiceId);
        Voice voice = null;
        for (Voice candidate : voices())
            if (candidate.id.equals(voiceId)) {
                voice = candidate;
                break;
            }
        if (voice == null)
            throw new ErrorCodes.Failure(ErrorCodes.E201, "Voice not installed: " + voiceId);
        Pack enginePack = find(voice.engineId, null);
        if (enginePack == null)
            throw new ErrorCodes.Failure(ErrorCodes.E201, "Voice engine is not installed: " + voiceId);
        return enginePack;
    }

    synchronized Engine open(String voiceId) throws IOException {
        Pack enginePack = enginePack(voiceId);
        Phonemes.init(context);
        Map<String, File> voiceFiles = new LinkedHashMap<>();
        Set<String> used = new HashSet<>();
        used.add(enginePack.id);
        StringBuilder key = new StringBuilder(enginePack.id + "@" + enginePack.version);
        for (Pack pack : latest()) {
            if (!pack.id.equals(enginePack.id)
                    && !(pack.kind.equals("voice") && pack.arch.equals(enginePack.arch))) continue;
            File voices = new File(directory(pack), "voices.json");
            if (!voices.isFile()) continue;
            voiceFiles.put(pack.id, voices);
            used.add(pack.id);
            key.append('|').append(pack.id).append('@').append(pack.version);
        }
        Pack codec = null;
        for (String dependency : enginePack.requires) {
            int at = dependency.indexOf('@');
            Pack pack = find(dependency.substring(0, at), dependency.substring(at + 1));
            if (pack == null)
                throw new ErrorCodes.Failure(ErrorCodes.E201, "Required model is not installed: " + dependency);
            if (pack.kind.equals("codec")) codec = pack;
            used.add(pack.id);
            key.append('|').append(dependency);
        }
        if (active != null && key.toString().equals(activeKey)) return active;
        if (active != null) {
            if (leases > 0)
                throw new ErrorCodes.Failure(ErrorCodes.E202, ErrorCodes.message(ErrorCodes.E202));
            active.close();
        }
        Engine impl;
        String modelId = enginePack.id + "@" + enginePack.version;
        try {
            if (enginePack.engine.equals("nano")) {
                impl = new Nano(directory(enginePack), modelId, voiceFiles);
            } else {
                if (codec == null)
                    throw new ErrorCodes.Failure(ErrorCodes.E201, "Turbo codec is not installed");
                impl = new Turbo(directory(enginePack), directory(codec), modelId, voiceFiles, dynamicCodecGraph(codec));
            }
        } catch (ErrorCodes.Failure e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new ErrorCodes.Failure(ErrorCodes.E202, ErrorCodes.message(ErrorCodes.E202), e);
        }
        activeKey = key.toString();
        activePacks = used;
        leases = 0;
        active = new ManagedEngine(impl);
        return active;
    }

    /**
     * Opens the voice and records that the caller is using the engine. A leased engine is never
     * closed by {@link #closeIfIdle(Engine)}, and a different engine cannot replace it until every
     * lease is released.
     */
    synchronized Engine openLeased(String voiceId) throws IOException {
        Engine engine = open(voiceId);
        leases++;
        return engine;
    }

    synchronized void release(Engine engine) {
        if (engine != null && engine == active && leases > 0) {
            leases--;
            if (leases == 0) notifyAll();
        }
    }

    /**
     * Waits up to {@code timeoutMs} for every caller holding a lease on the active engine to
     * release it. Waiting happens without blocking {@link #release(Engine)}.
     */
    synchronized void awaitIdle(long timeoutMs) throws InterruptedException {
        long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
        while (active != null && leases > 0) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) return;
            wait(Math.max(1L, Math.min(remaining / 1_000_000L, 200L)));
        }
    }

    /** Closes the engine only if it is still the active one and nobody is using it. */
    synchronized void closeIfIdle(Engine engine) {
        if (engine == null || engine != active || leases > 0) return;
        engine.close();
    }

    private final class ManagedEngine implements Engine {
        private final Engine delegate;
        private boolean closed;

        ManagedEngine(Engine delegate) { this.delegate = delegate; }

        @Override public String modelId() { return delegate.modelId(); }
        @Override public int sampleRate() { return delegate.sampleRate(); }
        @Override public List<Voice> voices() { return delegate.voices(); }
        @Override public float[] speak(String text, String voiceId, BooleanSupplier cancelled) throws IOException {
            return delegate.speak(text, voiceId, cancelled);
        }
        @Override public void stream(String text, String voiceId, BooleanSupplier cancelled, Output output)
                throws IOException {
            delegate.stream(text, voiceId, cancelled, output);
        }
        @Override public float[] speakWithPhones(String text, Map<String, String> phones, String voiceId,
                                                BooleanSupplier cancelled) throws IOException {
            return delegate.speakWithPhones(text, phones, voiceId, cancelled);
        }
        @Override public void streamWithPhones(String text, Map<String, String> phones, String voiceId,
                                               BooleanSupplier cancelled, Output output) throws IOException {
            delegate.streamWithPhones(text, phones, voiceId, cancelled, output);
        }
        @Override public void close() {
            synchronized (ModelStore.this) {
                if (closed) return;
                closed = true;
                delegate.close();
                if (active == this) {
                    active = null;
                    activeKey = null;
                    activePacks = Collections.emptySet();
                    leases = 0;
                }
            }
        }
    }

    // ------------------------------------------------------- prototype migration

    /**
     * Moves the prototype's bundled {@code files/nano-v1} model into the pack layout so an
     * existing installation keeps its narrator without downloading 284 MB again.
     */
    synchronized boolean importLegacyNano() {
        File legacy = new File(context.getFilesDir(), "nano-v1");
        if (!legacy.isDirectory()) return false;
        if (!latest().isEmpty()) return false;
        try {
            Pack catalogPack = null;
            for (Pack pack : catalog())
                if (pack.id.equals("vieneu-nano") && pack.kind.equals("engine")) {
                    catalogPack = pack;
                    break;
                }
            if (catalogPack == null) return false;
            JSONArray files = catalogPack.manifest.getJSONArray("files");
            Map<String, String> names = new HashMap<>();
            for (int i = 0; i < files.length(); i++) {
                JSONObject file = files.getJSONObject(i);
                String path = file.getString("path");
                String legacyName = path.equals("voices.json") ? "voices_v3_nano.json" : path;
                File source = new File(legacy, legacyName);
                if (!source.isFile() || source.length() != file.getLong("size")) return false;
                verify(source, file.getLong("size"), file.getString("sha256"));
                names.put(path, legacyName);
            }
            File target = directory(catalogPack);
            File parent = target.getParentFile();
            if (!parent.mkdirs() && !parent.isDirectory()) return false;
            File partial = new File(parent, catalogPack.version + ".partial");
            remove(partial);
            if (!legacy.renameTo(partial)) {
                // Fall back to file-by-file moves when the directory itself cannot be renamed.
                if (!partial.mkdirs()) return false;
                for (Map.Entry<String, String> entry : names.entrySet()) {
                    File from = new File(legacy, entry.getValue());
                    File to = new File(partial, entry.getKey());
                    File toParent = to.getParentFile();
                    if (!toParent.mkdirs() && !toParent.isDirectory()) return false;
                    if (!from.renameTo(to)) Files.copy(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                remove(legacy);
            } else {
                // The moved directory kept the prototype's file names; rename the ones the
                // pack manifest expects (the bundled preset file was called differently).
                for (Map.Entry<String, String> entry : names.entrySet()) {
                    if (entry.getKey().equals(entry.getValue())) continue;
                    File from = new File(partial, entry.getValue());
                    File to = new File(partial, entry.getKey());
                    if (!from.renameTo(to)) return false;
                }
            }
            publish(catalogPack, partial, target);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
