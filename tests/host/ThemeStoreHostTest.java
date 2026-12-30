import com.gen5w.launcher.ipc.AppSearchMatcher;
import com.gen5w.launcher.ipc.CarLightDebouncer;
import com.gen5w.launcher.ipc.ClimateIntakeSpec;
import com.gen5w.launcher.ipc.DriverProfileNormalizer;
import com.gen5w.launcher.ipc.NowPlayingNormalizer;
import com.gen5w.launcher.ipc.TemperatureNormalizer;
import com.gen5w.launcher.ipc.UtilityModeSpec;
import com.gen5w.launcher.ipc.WindowCommandSpec;
import com.gen5w.launcher.render.SafeThemeZipExtractor;
import com.gen5w.launcher.store.StoreThemeListing;
import com.gen5w.launcher.store.StoreTlsHelper;
import com.gen5w.launcher.store.ThemeStoreClient;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.net.ssl.X509TrustManager;

/**
 * Host JVM verification suite covering KitKat TLS trust roots, Store HTTP/JSON client,
 * compatibility checks, streaming SHA-256 download, and SafeThemeZipExtractor security guards.
 */
public final class ThemeStoreHostTest {
    private static final byte[] PNG_HDR = new byte[] {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
    };
    private static final byte[] JPG_HDR = new byte[] {
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 0x4A, 0x46, 0x49, 0x46
    };
    private static final byte[] TTF_HDR = new byte[] {
            0x00, 0x01, 0x00, 0x00, 0x00, 0x0F, 0x00, (byte) 0x80
    };

    private static final String VALID_LAYOUT = "{\n"
            + "  \"formatVersion\": 2,\n"
            + "  \"id\": \"autumn-ronin\",\n"
            + "  \"name\": \"Autumn Ronin\",\n"
            + "  \"author\": \"Tapple\",\n"
            + "  \"version\": \"1.2.0\",\n"
            + "  \"root\": {\n"
            + "    \"id\": \"r\", \"type\": \"panel\", \"layout\": \"flex_row\",\n"
            + "    \"children\": [{\"id\": \"b\", \"kind\": \"tile\", \"title\": \"EV\", \"action\": {\"type\": \"root_start\", \"package\": \"com.example\", \"class\": \".Main\"}}]\n"
            + "  }\n"
            + "}\n";

    private static final String VALID_SVGREPO = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
            + "<!DOCTYPE svg PUBLIC \"-//W3C//DTD SVG 1.1//EN\" \"http://www.w3.org/Graphics/SVG/1.1/DTD/svg11.dtd\">\n"
            + "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\"><path d=\"M2 2h20v20z\"/></svg>\n";

    public static void main(String[] args) throws Exception {
        boolean runLive = args != null && Arrays.asList(args).contains("--live");

        File tmpRoot = java.nio.file.Files.createTempDirectory("gen5w-store-test-").toFile();
        try {
            testTlsRootsEmbedded();
            testCompatibilityAndFormatting();
            testBundledDefaultPackContainsThemeStore();
            testTemperatureNormalizerCrossUnit();
            testCarTemperaturePreferenceEnforcement();
            testCarDistanceUnitPreferenceEnforcement();
            testStoreHttpMockClient(tmpRoot);
            testStoreMediaQueryAndJsonParsing();
            testStorePreviewVideoDownload(tmpRoot);
            testSafeZipExtractorPassAndSecurity(tmpRoot);
            testLegacyThemeBackwardsCompatibility(tmpRoot);
            testNowPlayingNormalizationAndBitmasks(tmpRoot);
            testAppSearchMatcher();
            testDriverProfileNormalizer();
            testSwipeEnabledAndVisibilitySchemaParsing();
            testLiveMapAndDayNightSchemaParsing();
            testCarLightTunnelDebounce();
            testClimateIntakeRecircSpec();
            testWindowCommandPolarity();
            testUtilityModeSpec();
            if (runLive) {
                testLiveStoreEndpoint(tmpRoot);
            }
            System.out.println("ALL HOST STORE & SECURITY TESTS PASSED" + (runLive ? " (INCLUDING LIVE HTTPS)" : ""));
        } finally {
            deleteTree(tmpRoot);
        }
    }

    private static void testTlsRootsEmbedded() throws Exception {
        X509TrustManager tm = StoreTlsHelper.getCompositeTrustManager();
        X509Certificate[] issuers = tm.getAcceptedIssuers();
        boolean hasX1 = false;
        boolean hasX2 = false;
        boolean hasGtsR1 = false;
        boolean hasGtsR4 = false;
        boolean hasDigiG2 = false;
        for (X509Certificate c : issuers) {
            String dn = c.getSubjectX500Principal().getName();
            if (dn.contains("CN=ISRG Root X1")) hasX1 = true;
            if (dn.contains("CN=ISRG Root X2")) hasX2 = true;
            if (dn.contains("CN=GTS Root R1")) hasGtsR1 = true;
            if (dn.contains("CN=GTS Root R4")) hasGtsR4 = true;
            if (dn.contains("CN=DigiCert Global Root G2")) hasDigiG2 = true;
        }
        check(hasX1, "ISRG Root X1 missing from composite TrustManager");
        check(hasX2, "ISRG Root X2 missing from composite TrustManager");
        check(hasGtsR1, "GTS Root R1 missing from composite TrustManager");
        check(hasGtsR4, "GTS Root R4 missing from composite TrustManager");
        check(hasDigiG2, "DigiCert Global Root G2 missing from composite TrustManager");
        check(StoreTlsHelper.getSocketFactory() != null, "TLSv1.2 SSLSocketFactory null");
        System.out.println("ok  StoreTlsHelper: ISRG X1/X2 + GTS R1/R4 + DigiCert G2 loaded & Tls12SocketFactory ready");
    }

    private static void testBundledDefaultPackContainsThemeStore() throws Exception {
        File defLayout = new File("app/assets/packs/default/layout.json");
        if (!defLayout.isFile()) {
            defLayout = new File("../app/assets/packs/default/layout.json");
        }
        check(defLayout.isFile(), "Default layout.json not found");
        String json = new String(readAll(defLayout), StandardCharsets.UTF_8);
        com.gen5w.launcher.model.ThemePack pack = com.gen5w.launcher.model.ThemePack.fromJson(json, "bundled:default", "");
        check(pack != null && pack.root != null, "Default layout failed to parse");
        check(json.contains("\"open_theme_store\""), "Default layout must contain front-and-center open_theme_store tile");
        check(json.contains("\"media.art\"") && json.contains("\"media.title\"") && json.contains("\"media_play_pause\""),
                "Default layout must showcase composable Now Playing bindings and transport controls");
        check(new File(defLayout.getParentFile(), "icons/store.svg").isFile(), "icons/store.svg missing from default pack");
        for (String ic : new String[] { "play.svg", "pause.svg", "skip_prev.svg", "skip_next.svg", "disc.svg" }) {
            check(new File(defLayout.getParentFile(), "icons/" + ic).isFile(), "icons/" + ic + " missing from default pack");
        }
        System.out.println("ok  Bundled default layout.json parses cleanly with Now Playing + Theme Store showcase");
    }

    private static void testCompatibilityAndFormatting() {
        StoreThemeListing l = new StoreThemeListing();
        l.minAppVersion = "0.3.4";
        l.compatibleVersions.add("0.3.4+");
        check(l.isCompatibleWith("0.3.5"), "0.3.4+ should match 0.3.5");
        check(l.isCompatibleWith("0.5.0"), "0.3.4+ should match 0.5.0");
        check(!l.isCompatibleWith("0.3.3"), "0.3.4+ must not match 0.3.3");

        StoreThemeListing newer = new StoreThemeListing();
        newer.minAppVersion = "0.4.0";
        newer.compatibleVersions.add("0.4.0+");
        check(!newer.isCompatibleWith("0.3.5"), "0.4.0+ must warn on 0.3.5");
        check(newer.isCompatibleWith("0.5.0"), "0.4.0+ should match 0.5.0");

        long ms = StoreThemeListing.parseIsoUtcMillis("2026-11-19T00:45:21Z");
        check(ms > 0L, "ISO timestamp parsing failed");
        check("1.0 MB".equals(StoreThemeListing.formatByteSize(1024L * 1024L)), "byte formatting mismatch");
        System.out.println("ok  StoreThemeListing: semantic compatibility & UTC parsing verified");
    }

    private static void testStoreHttpMockClient(File tmpRoot) throws Exception {
        final File pkgZip = new File(tmpRoot, "sample_store.zip");
        Map<String, byte[]> files = validThemeFiles();
        writeZip(pkgZip, files, -1);
        final byte[] pkgBytes = readAll(pkgZip);
        final String pkgSha = sha256Hex(pkgBytes);

        final boolean[] useFallbackRoot = { false };
        final boolean[] fail500 = { false };
        final String[] lastQueryString = { "" };

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                String path = ex.getRequestURI().getPath();
                String rawQuery = ex.getRequestURI().getRawQuery();
                if ("/api/v1/themes".equals(path) || "/".equals(path)) {
                    lastQueryString[0] = rawQuery == null ? "" : rawQuery;
                }
                if (fail500[0]) {
                    byte[] err = "internal error".getBytes(StandardCharsets.UTF_8);
                    ex.sendResponseHeaders(500, err.length);
                    ex.getResponseBody().write(err);
                    ex.close();
                    return;
                }
                if ("/api/v1/themes".equals(path) && useFallbackRoot[0]) {
                    ex.sendResponseHeaders(404, -1);
                    ex.close();
                    return;
                }
                if ("/api/v1/themes".equals(path) || "/".equals(path)) {
                    String json = "{\n"
                            + "  \"apiVersion\": 1,\n"
                            + "  \"generatedAt\": \"2026-11-19T01:00:00Z\",\n"
                            + "  \"categories\": [\"AnimeOnly\", \"Nature\"],\n"
                            + "  \"themes\": [\n"
                            + "    {\"id\": \"older-one\", \"name\": \"Older\", \"author\": \"A\", \"version\": \"1.0.0\", \"revision\": 1, \"category\": \"Nature\", \"updatedAt\": \"2026-11-01T10:00:00Z\", \"downloadUrl\": \"/downloads/sample.zip\", \"thumbnailUrl\": \"/thumbs/t.png\", \"sha256\": \"" + pkgSha + "\", \"fileSizeBytes\": " + pkgBytes.length + "},\n"
                            + "    {\"id\": \"autumn-ronin\", \"name\": \"Autumn Ronin\", \"author\": \"Tapple\", \"version\": \"1.2.0\", \"revision\": 2, \"category\": \"AnimeOnly\", \"updatedAt\": \"2026-11-18T12:00:00Z\", \"downloadUrl\": \"/downloads/sample.zip\", \"thumbnailUrl\": \"/thumbs/t.png\", \"sha256\": \"" + pkgSha + "\", \"fileSizeBytes\": " + pkgBytes.length + "}\n"
                            + "  ]\n"
                            + "}\n";
                    byte[] body = json.getBytes(StandardCharsets.UTF_8);
                    ex.getResponseHeaders().set("Content-Type", "application/json");
                    ex.sendResponseHeaders(200, body.length);
                    ex.getResponseBody().write(body);
                    ex.close();
                    return;
                }
                if ("/downloads/sample.zip".equals(path)) {
                    ex.getResponseHeaders().set("Content-Type", "application/zip");
                    ex.sendResponseHeaders(200, pkgBytes.length);
                    try (OutputStream os = ex.getResponseBody()) {
                        os.write(pkgBytes);
                    }
                    return;
                }
                if ("/thumbs/t.png".equals(path)) {
                    ex.sendResponseHeaders(200, PNG_HDR.length);
                    ex.getResponseBody().write(PNG_HDR);
                    ex.close();
                    return;
                }
                ex.sendResponseHeaders(404, -1);
                ex.close();
            }
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            ThemeStoreClient client = new ThemeStoreClient(base);

            // 1. Server categories respected & newest-first enforced & includeMedia=true sent
            StoreThemeListing.CatalogResult cat = client.fetchCatalog("", "");
            check(cat.ok, "Expected ok catalog: " + cat.errorMessage);
            check(lastQueryString[0].contains("includeMedia=true") && lastQueryString[0].contains("sort=newest"),
                    "Catalog request must include includeMedia=true&sort=newest, got: " + lastQueryString[0]);
            check(cat.categories.equals(Arrays.asList("AnimeOnly", "Nature")),
                    "Categories mismatch (must match server strictly): " + cat.categories);
            check(cat.themes.size() == 2, "Expected 2 themes");
            check("autumn-ronin".equals(cat.themes.get(0).id), "Expected newest theme first");

            // 2. Fallback to GET / on 404
            useFallbackRoot[0] = true;
            StoreThemeListing.CatalogResult fb = client.fetchCatalog("AnimeOnly", "ronin");
            check(fb.ok && fb.themes.size() == 1, "Expected 404 fallback + filter match");

            // 3. No demo fallback when offline / HTTP 500
            fail500[0] = true;
            StoreThemeListing.CatalogResult err = client.fetchCatalog("", "");
            check(!err.ok && err.themes.isEmpty(), "Error must fail explicitly without demo fallback");
            fail500[0] = false;

            // 4. Streaming package download + SHA-256 pass + mismatch fail cleanup
            File dstGood = new File(tmpRoot, "dl_good.zip");
            final long[] lastProg = { 0L };
            client.downloadPackageStreamed(cat.themes.get(0).downloadUrl, dstGood, pkgSha,
                    new ThemeStoreClient.ProgressListener() {
                        @Override
                        public void onProgress(long bytesRead, long totalBytes) {
                            lastProg[0] = bytesRead;
                        }
                    }, null);
            check(dstGood.isFile() && lastProg[0] == pkgBytes.length, "Streamed download size mismatch");

            File dstBadSha = new File(tmpRoot, "dl_badsha.zip");
            boolean shaRejected = false;
            try {
                client.downloadPackageStreamed(cat.themes.get(0).downloadUrl, dstBadSha,
                        "0000000000000000000000000000000000000000000000000000000000000000", null, null);
            } catch (Exception expected) {
                shaRejected = expected.getMessage().contains("SHA-256");
            }
            check(shaRejected && !dstBadSha.exists(), "SHA-256 mismatch must fail and remove staged file");

            // 5. Production HTTPS client must block plain http:// URLs
            ThemeStoreClient prodClient = new ThemeStoreClient(ThemeStoreClient.DEFAULT_BASE_URL);
            check("".equals(prodClient.resolveStoreUrl("http://insecure.example.com/a.zip")),
                    "Production client must reject non-HTTPS asset URLs");

            System.out.println("ok  ThemeStoreClient: catalog, categories, newest sort, 404 fallback, offline error, streamed SHA-256 verified");
        } finally {
            server.stop(0);
        }
    }

    private static void testStoreMediaQueryAndJsonParsing() throws Exception {
        // 1. Query string construction must include includeMedia=true&sort=newest
        String qsEmpty = ThemeStoreClient.buildQueryString("", "");
        check("?includeMedia=true&sort=newest".equals(qsEmpty),
                "Unexpected empty-filter query string: " + qsEmpty);
        String qsAll = ThemeStoreClient.buildQueryString("All Categories", "  ");
        check("?includeMedia=true&sort=newest".equals(qsAll),
                "All Categories should omit category param: " + qsAll);
        String qsFiltered = ThemeStoreClient.buildQueryString("EV & Telemetry", "ronin");
        check(qsFiltered.startsWith("?includeMedia=true&sort=newest&")
                && qsFiltered.contains("category=EV+%26+Telemetry")
                && qsFiltered.contains("q=ronin"),
                "Unexpected filtered query string: " + qsFiltered);

        // 2. Duration formatting helpers
        check("".equals(StoreThemeListing.formatDurationMs(0L)), "0ms duration must be empty");
        check("1s".equals(StoreThemeListing.formatDurationMs(400L)), "Sub-second >0ms must clamp to 1s");
        check("12s".equals(StoreThemeListing.formatDurationMs(12400L)), "12400ms must format as 12s");
        check("1:05".equals(StoreThemeListing.formatDurationMs(65000L)), "65000ms must format as 1:05");

        // 3. Full v1.4 JSON parsing with production HTTPS client
        ThemeStoreClient prod = new ThemeStoreClient(ThemeStoreClient.DEFAULT_BASE_URL);
        String catalogJson = "{\n"
                + "  \"apiVersion\": 1,\n"
                + "  \"generatedAt\": \"2026-12-29T20:00:00Z\",\n"
                + "  \"categories\": [\"EV & Telemetry\"],\n"
                + "  \"themes\": [\n"
                + "    {\n"
                + "      \"id\": \"rich-media-theme\",\n"
                + "      \"name\": \"Rich Media\",\n"
                + "      \"updatedAt\": \"2026-12-29T20:05:00Z\",\n"
                + "      \"downloadUrl\": \"/downloads/rich.zip\",\n"
                + "      \"thumbnailUrl\": \"/thumbnails/rich.png\",\n"
                + "      \"screenshots\": [\n"
                + "        {\"url\": \"/media/rich_1.png\", \"contentType\": \"image/png\", \"width\": 960, \"height\": 360},\n"
                + "        {\"url\": \"https://cdn.ioniqthemes.com/rich_2.jpg\", \"contentType\": \"image/jpeg\", \"width\": 1920, \"height\": 720},\n"
                + "        {\"url\": \"http://insecure.example.com/evil.png\", \"contentType\": \"image/png\", \"width\": 960, \"height\": 360},\n"
                + "        {\"url\": \"javascript:alert(1)\", \"contentType\": \"image/png\", \"width\": 10, \"height\": 10},\n"
                + "        {\"url\": \"\", \"contentType\": \"image/png\"},\n"
                + "        {\"url\": null}\n"
                + "      ],\n"
                + "      \"previewVideo\": {\n"
                + "        \"url\": \"/media/rich_demo.mp4\",\n"
                + "        \"contentType\": \"video/mp4\",\n"
                + "        \"posterUrl\": \"/media/rich_poster.jpg\",\n"
                + "        \"posterContentType\": \"image/jpeg\",\n"
                + "        \"width\": 960,\n"
                + "        \"height\": 360,\n"
                + "        \"durationMs\": 12400,\n"
                + "        \"fileSizeBytes\": 1887436\n"
                + "      }\n"
                + "    },\n"
                + "    {\n"
                + "      \"id\": \"legacy-no-media\",\n"
                + "      \"name\": \"Legacy Theme\",\n"
                + "      \"updatedAt\": \"2026-12-29T20:04:00Z\",\n"
                + "      \"downloadUrl\": \"/downloads/legacy.zip\",\n"
                + "      \"thumbnailUrl\": \"/thumbnails/legacy.png\"\n"
                + "    },\n"
                + "    {\n"
                + "      \"id\": \"unsafe-video-url\",\n"
                + "      \"name\": \"Unsafe Video\",\n"
                + "      \"updatedAt\": \"2026-12-29T20:03:00Z\",\n"
                + "      \"downloadUrl\": \"/downloads/unsafe.zip\",\n"
                + "      \"thumbnailUrl\": \"/thumbnails/unsafe.png\",\n"
                + "      \"screenshots\": [],\n"
                + "      \"previewVideo\": {\n"
                + "        \"url\": \"http://insecure.example.com/demo.mp4\",\n"
                + "        \"posterUrl\": \"https://market.ioniqthemes.com/media/p.jpg\",\n"
                + "        \"durationMs\": 8000\n"
                + "      }\n"
                + "    },\n"
                + "    {\n"
                + "      \"id\": \"unsafe-poster-only\",\n"
                + "      \"name\": \"Unsafe Poster\",\n"
                + "      \"updatedAt\": \"2026-12-29T20:02:00Z\",\n"
                + "      \"downloadUrl\": \"/downloads/poster.zip\",\n"
                + "      \"thumbnailUrl\": \"/thumbnails/poster.png\",\n"
                + "      \"screenshots\": null,\n"
                + "      \"previewVideo\": {\n"
                + "        \"url\": \"/media/safe_demo.mp4\",\n"
                + "        \"posterUrl\": \"http://insecure.example.com/bad_poster.jpg\",\n"
                + "        \"durationMs\": 65000,\n"
                + "        \"fileSizeBytes\": 2097152\n"
                + "      }\n"
                + "    },\n"
                + "    {\n"
                + "      \"id\": \"null-fields-theme\",\n"
                + "      \"name\": \"Null Fields\",\n"
                + "      \"updatedAt\": \"2026-12-29T20:01:00Z\",\n"
                + "      \"downloadUrl\": \"/downloads/nulls.zip\",\n"
                + "      \"thumbnailUrl\": \"/thumbnails/nulls.png\",\n"
                + "      \"screenshots\": null,\n"
                + "      \"previewVideo\": {\n"
                + "        \"url\": \"/media/null_poster_demo.mp4\",\n"
                + "        \"posterUrl\": null,\n"
                + "        \"contentType\": null\n"
                + "      }\n"
                + "    }\n"
                + "  ]\n"
                + "}\n";

        StoreThemeListing.CatalogResult res = prod.parseCatalogResponse(catalogJson, "", "");
        check(res.ok && res.themes.size() == 5, "Expected 5 parsed themes, got " + res.themes.size());

        // Rich media theme
        StoreThemeListing rich = res.themes.get(0);
        check("rich-media-theme".equals(rich.id), "Expected rich-media-theme first");
        check(rich.hasExtraScreenshots() && rich.hasPreviewVideo() && rich.hasExtraMedia(),
                "Rich media helpers must all return true");
        check(rich.screenshots.size() == 2,
                "Unsafe/empty screenshots must be stripped; expected 2 valid, got " + rich.screenshots.size());
        check("https://market.ioniqthemes.com/media/rich_1.png".equals(rich.screenshots.get(0).url)
                && "image/png".equals(rich.screenshots.get(0).contentType)
                && rich.screenshots.get(0).width == 960 && rich.screenshots.get(0).height == 360,
                "Relative screenshot resolution/fields mismatch: " + rich.screenshots.get(0).url);
        check("https://cdn.ioniqthemes.com/rich_2.jpg".equals(rich.screenshots.get(1).url)
                && rich.screenshots.get(1).width == 1920 && rich.screenshots.get(1).height == 720,
                "Absolute HTTPS screenshot mismatch");
        check(rich.previewVideo != null
                && "https://market.ioniqthemes.com/media/rich_demo.mp4".equals(rich.previewVideo.url)
                && "https://market.ioniqthemes.com/media/rich_poster.jpg".equals(rich.previewVideo.posterUrl)
                && "video/mp4".equals(rich.previewVideo.contentType)
                && "image/jpeg".equals(rich.previewVideo.posterContentType)
                && rich.previewVideo.width == 960 && rich.previewVideo.height == 360
                && rich.previewVideo.durationMs == 12400L && rich.previewVideo.fileSizeBytes == 1887436L
                && "12s".equals(rich.formatVideoDuration()),
                "previewVideo parsing/resolution mismatch");

        // Legacy theme without media fields
        StoreThemeListing legacy = res.themes.get(1);
        check("legacy-no-media".equals(legacy.id)
                && legacy.screenshots.isEmpty() && legacy.previewVideo == null
                && !legacy.hasExtraScreenshots() && !legacy.hasPreviewVideo() && !legacy.hasExtraMedia()
                && "".equals(legacy.formatVideoDuration()),
                "Legacy theme without media fields must parse cleanly with empty media");

        // Unsafe HTTP previewVideo URL must be dropped completely
        StoreThemeListing unsafeVid = res.themes.get(2);
        check("unsafe-video-url".equals(unsafeVid.id)
                && unsafeVid.previewVideo == null && !unsafeVid.hasPreviewVideo() && !unsafeVid.hasExtraMedia(),
                "Non-HTTPS previewVideo.url must be rejected");

        // Valid HTTPS previewVideo URL with unsafe HTTP posterUrl -> video kept, poster stripped
        StoreThemeListing unsafePoster = res.themes.get(3);
        check("unsafe-poster-only".equals(unsafePoster.id)
                && unsafePoster.hasPreviewVideo()
                && "https://market.ioniqthemes.com/media/safe_demo.mp4".equals(unsafePoster.previewVideo.url)
                && "".equals(unsafePoster.previewVideo.posterUrl)
                && "1:05".equals(unsafePoster.formatVideoDuration()),
                "Non-HTTPS previewVideo.posterUrl must be stripped while valid video URL is preserved");

        // Explicit JSON null fields must NOT turn into literal "null" URLs
        StoreThemeListing nullFields = res.themes.get(4);
        check("null-fields-theme".equals(nullFields.id)
                && nullFields.hasPreviewVideo()
                && "https://market.ioniqthemes.com/media/null_poster_demo.mp4".equals(nullFields.previewVideo.url)
                && "".equals(nullFields.previewVideo.posterUrl)
                && "".equals(nullFields.previewVideo.contentType),
                "JSON null posterUrl/contentType must parse as empty string");

        System.out.println("ok  Store v1.4 media query (?includeMedia=true) & JSON parsing (screenshots/previewVideo/HTTPS guards) verified");
    }

    private static void testStorePreviewVideoDownload(File tmpRoot) throws Exception {
        final byte[] validMp4 = new byte[4096];
        // Fake ISO BMFF ftyp box header
        byte[] ftyp = new byte[] { 0x00, 0x00, 0x00, 0x18, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm' };
        System.arraycopy(ftyp, 0, validMp4, 0, ftyp.length);
        for (int i = ftyp.length; i < validMp4.length; i++) {
            validMp4[i] = (byte) (i & 0xFF);
        }
        final byte[] oversizeMp4 = new byte[8192];
        Arrays.fill(oversizeMp4, (byte) 0x5A);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", new HttpHandler() {
            @Override
            public void handle(HttpExchange ex) throws IOException {
                String path = ex.getRequestURI().getPath();
                if ("/media/demo.mp4".equals(path)) {
                    ex.getResponseHeaders().set("Content-Type", "video/mp4");
                    ex.sendResponseHeaders(200, validMp4.length);
                    try (OutputStream os = ex.getResponseBody()) {
                        os.write(validMp4);
                    }
                    return;
                }
                if ("/media/oversize_header.mp4".equals(path)) {
                    ex.getResponseHeaders().set("Content-Type", "video/mp4");
                    ex.sendResponseHeaders(200, oversizeMp4.length);
                    try (OutputStream os = ex.getResponseBody()) {
                        os.write(oversizeMp4);
                    }
                    return;
                }
                if ("/media/oversize_chunked.mp4".equals(path)) {
                    ex.getResponseHeaders().set("Content-Type", "video/mp4");
                    ex.sendResponseHeaders(200, 0); // chunked, no Content-Length
                    try (OutputStream os = ex.getResponseBody()) {
                        os.write(oversizeMp4);
                    }
                    return;
                }
                ex.sendResponseHeaders(404, -1);
                ex.close();
            }
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            ThemeStoreClient client = new ThemeStoreClient(base);
            File vidDir = new File(tmpRoot, "store_videos");

            // 1. Happy path + overwrite existing cached file cleanly
            File okDest = new File(vidDir, "happy.mp4");
            File okPart = new File(vidDir, "happy.mp4.part");
            File out = client.downloadPreviewVideoToFile("/media/demo.mp4", okDest, 1024L * 1024L);
            check(out.equals(okDest) && okDest.isFile() && okDest.length() == validMp4.length,
                    "Happy-path preview video download failed");
            check(Arrays.equals(validMp4, readAll(okDest)), "Downloaded preview video bytes mismatch");
            check(!okPart.exists(), ".part temp file must not remain after successful rename");

            // Second download to same dest must atomically replace without error on Windows
            File out2 = client.downloadPreviewVideoToFile("/media/demo.mp4", okDest, 1024L * 1024L);
            check(out2.isFile() && out2.length() == validMp4.length && !okPart.exists(),
                    "Replacing existing cached preview video failed");

            // 2. Oversize via Content-Length rejected & .part cleaned up
            File overHdrDest = new File(vidDir, "over_hdr.mp4");
            File overHdrPart = new File(vidDir, "over_hdr.mp4.part");
            boolean overHdrFailed = false;
            try {
                client.downloadPreviewVideoToFile("/media/oversize_header.mp4", overHdrDest, 2048L);
            } catch (IOException expected) {
                overHdrFailed = expected.getMessage() != null && expected.getMessage().contains("safety limit");
            }
            check(overHdrFailed && !overHdrDest.exists() && !overHdrPart.exists(),
                    "Content-Length oversize video must fail and clean up .part");

            // 3. Oversize via chunked stream (no Content-Length) rejected & .part cleaned up
            File overChunkDest = new File(vidDir, "over_chunk.mp4");
            File overChunkPart = new File(vidDir, "over_chunk.mp4.part");
            boolean overChunkFailed = false;
            try {
                client.downloadPreviewVideoToFile("/media/oversize_chunked.mp4", overChunkDest, 2048L);
            } catch (IOException expected) {
                overChunkFailed = expected.getMessage() != null && expected.getMessage().contains("safety limit");
            }
            check(overChunkFailed && !overChunkDest.exists() && !overChunkPart.exists(),
                    "Chunked oversize video must fail and clean up .part");

            // 4. HTTP 404 rejected & .part cleaned up
            File missingDest = new File(vidDir, "missing.mp4");
            File missingPart = new File(vidDir, "missing.mp4.part");
            boolean missingFailed = false;
            try {
                client.downloadPreviewVideoToFile("/media/missing.mp4", missingDest, 1024L * 1024L);
            } catch (IOException expected) {
                missingFailed = expected.getMessage() != null && expected.getMessage().contains("404");
            }
            check(missingFailed && !missingDest.exists() && !missingPart.exists(),
                    "HTTP 404 preview video must fail and clean up .part");

            // 5. CancelFlag aborts download & cleans up .part
            File cancelDest = new File(vidDir, "cancelled.mp4");
            File cancelPart = new File(vidDir, "cancelled.mp4.part");
            boolean cancelFailed = false;
            try {
                client.downloadPreviewVideoToFile("/media/demo.mp4", cancelDest, 1024L * 1024L,
                        new ThemeStoreClient.CancelFlag() {
                            @Override
                            public boolean isCancelled() {
                                return true;
                            }
                        });
            } catch (IOException expected) {
                cancelFailed = expected.getMessage() != null && expected.getMessage().toLowerCase().contains("cancel");
            }
            check(cancelFailed && !cancelDest.exists() && !cancelPart.exists(),
                    "Cancelled preview video download must fail and clean up .part");

            // 6. Production HTTPS client blocks plain http:// video URL
            ThemeStoreClient prod = new ThemeStoreClient(ThemeStoreClient.DEFAULT_BASE_URL);
            File blockedDest = new File(vidDir, "blocked.mp4");
            boolean httpBlocked = false;
            try {
                prod.downloadPreviewVideoToFile("http://insecure.example.com/demo.mp4", blockedDest, 1024L * 1024L);
            } catch (IOException expected) {
                httpBlocked = true;
            }
            check(httpBlocked && !blockedDest.exists(), "Production client must block non-HTTPS video URL");

            System.out.println("ok  ThemeStoreClient.downloadPreviewVideoToFile: happy path, Content-Length & chunked oversize + .part cleanup, 404, cancel & HTTPS guard verified");
        } finally {
            server.stop(0);
        }
    }

    private static void testSafeZipExtractorPassAndSecurity(File tmpRoot) throws Exception {
        // Valid package extraction
        File validZip = new File(tmpRoot, "valid.zip");
        writeZip(validZip, validThemeFiles(), -1);
        SafeThemeZipExtractor.ZipSummary sum = SafeThemeZipExtractor.inspectSummary(validZip);
        check(sum.error.isEmpty() && "autumn-ronin".equals(sum.id) && "Anime".equals(sum.category) && sum.thumbnailBytes != null,
                "inspectSummary failed: " + sum.error);

        File outDir = new File(tmpRoot, "installed/autumn-ronin");
        SafeThemeZipExtractor.ExtractResult res = SafeThemeZipExtractor.extractSafely(validZip, outDir);
        check("Autumn Ronin".equals(res.pack.name), "Extracted pack mismatch");
        check(new File(outDir, "anim/wave/frames.json").isFile(), "Missing anim frames.json");
        check(new File(outDir, "fonts/ui.ttf").isFile(), "Missing font");

        // Ensure malicious zips fail AND preserve existing outDir intact!
        expectZipBlocked(tmpRoot, "multi_theme.zip", withAdded(validThemeFiles(), "packs/extra/layout.json", VALID_LAYOUT.getBytes(StandardCharsets.UTF_8)), outDir, "multiple");
        expectZipBlocked(tmpRoot, "zip_slip.zip", withAdded(validThemeFiles(), "icons/../../evil.png", PNG_HDR), outDir, "unsafe");
        expectZipBlocked(tmpRoot, "disallowed_dir.zip", withAdded(validThemeFiles(), "scripts/evil.png", PNG_HDR), outDir, "whitelist");
        expectZipBlocked(tmpRoot, "disallowed_ext.zip", withAdded(validThemeFiles(), "img/page.html", "<html>".getBytes(StandardCharsets.UTF_8)), outDir, "Disallowed file type");
        expectZipBlocked(tmpRoot, "mz_spoof.zip", withAdded(validThemeFiles(), "img/bad.png", new byte[] { 0x4D, 0x5A, 0x00, 0x01 }), outDir, "executable");
        expectZipBlocked(tmpRoot, "svg_script.zip", withAdded(validThemeFiles(), "icons/xss.svg", "<svg xmlns='http://www.w3.org/2000/svg'><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8)), outDir, "script");
        expectZipBlocked(tmpRoot, "svg_entity.zip", withAdded(validThemeFiles(), "icons/xxe.svg", "<!DOCTYPE svg [<!ENTITY x 'y'>]><svg xmlns='http://www.w3.org/2000/svg'/>".getBytes(StandardCharsets.UTF_8)), outDir, "ENTITY");
        expectZipBlocked(tmpRoot, "svg_onload.zip", withAdded(validThemeFiles(), "icons/ev.svg", "<svg xmlns='http://www.w3.org/2000/svg' onload='alert(1)'/>".getBytes(StandardCharsets.UTF_8)), outDir, "event handler");
        expectZipBlocked(tmpRoot, "svg_jsuri.zip", withAdded(validThemeFiles(), "icons/uri.svg", "<svg xmlns='http://www.w3.org/2000/svg'><a href='javascript:alert(1)'/></svg>".getBytes(StandardCharsets.UTF_8)), outDir, "script URI");

        // Symlink entry crafted via UNIX external attribute 0120777 (0xA1FF0000)
        File symlinkZip = new File(tmpRoot, "symlink.zip");
        writeZip(symlinkZip, validThemeFiles(), 0xA1FF0000);
        boolean symBlocked = false;
        try {
            SafeThemeZipExtractor.extractSafely(symlinkZip, outDir);
        } catch (Exception ex) {
            symBlocked = ex.getMessage().toLowerCase().contains("symbolic link");
        }
        check(symBlocked, "Symlink ZIP entry must be blocked");
        check(new File(outDir, "layout.json").isFile(), "Existing valid theme must survive failed extraction");

        System.out.println("ok  SafeThemeZipExtractor: valid extraction + 10 attack vector rejections verified");
    }

    private static void testLiveStoreEndpoint(File tmpRoot) throws Exception {
        ThemeStoreClient live = new ThemeStoreClient(ThemeStoreClient.DEFAULT_BASE_URL);
        StoreThemeListing.CatalogResult res = live.fetchCatalog("", "");
        check(res.ok, "Live market.ioniqthemes.com fetch failed: " + res.errorMessage);
        check(!res.categories.isEmpty(), "Live server returned empty categories");
        System.out.println("ok  LIVE HTTPS: market.ioniqthemes.com returned "
                + res.themes.size() + " themes across " + res.categories.size() + " server categories (includeMedia=true)");
        int withShots = 0;
        int withVideos = 0;
        for (StoreThemeListing item : res.themes) {
            if (item.hasExtraScreenshots()) {
                withShots++;
                for (StoreThemeListing.StoreScreenshot s : item.screenshots) {
                    check(s.url.startsWith("https://"), "Live screenshot URL must be HTTPS: " + s.url);
                }
            }
            if (item.hasPreviewVideo()) {
                withVideos++;
                check(item.previewVideo.url.startsWith("https://"), "Live previewVideo URL must be HTTPS: " + item.previewVideo.url);
                if (!item.previewVideo.posterUrl.isEmpty()) {
                    check(item.previewVideo.posterUrl.startsWith("https://"),
                            "Live previewVideo posterUrl must be HTTPS: " + item.previewVideo.posterUrl);
                }
            }
        }
        System.out.println("ok  LIVE HTTPS v1.4 media smoke: " + withShots + " theme(s) with screenshots, "
                + withVideos + " theme(s) with previewVideo");
        if (!res.themes.isEmpty()) {
            StoreThemeListing first = res.themes.get(0);
            if (!first.thumbnailUrl.isEmpty()) {
                byte[] thumb = live.downloadThumbnailBytes(first.thumbnailUrl, ThemeStoreClient.MAX_THUMBNAIL_BYTES);
                check(thumb != null && thumb.length > 8, "Live thumbnail download failed");
                System.out.println("ok  LIVE HTTPS thumbnail verified (" + thumb.length + " bytes)");
            }
            if (!first.downloadUrl.isEmpty()) {
                File dlZip = new File(tmpRoot, "live_pkg.zip");
                live.downloadPackageStreamed(first.downloadUrl, dlZip, first.sha256, null, null);
                File liveOut = new File(tmpRoot, "live_extracted");
                SafeThemeZipExtractor.ExtractResult exRes = SafeThemeZipExtractor.extractSafely(dlZip, liveOut);
                check(exRes.pack != null && exRes.fileCount > 0, "Live package extract returned empty");
                System.out.println("ok  LIVE HTTPS package verified & extracted ("
                        + exRes.fileCount + " files, " + (exRes.totalBytes / 1024L) + " KB, pack=" + exRes.pack.name + ")");
            }
        }
    }

    private static void expectZipBlocked(File tmpRoot, String name, Map<String, byte[]> files, File preservedDir, String token)
            throws Exception {
        File z = new File(tmpRoot, name);
        writeZip(z, files, -1);
        boolean blocked = false;
        String msg = "";
        try {
            SafeThemeZipExtractor.extractSafely(z, preservedDir);
        } catch (Exception ex) {
            blocked = true;
            msg = String.valueOf(ex.getMessage());
        }
        check(blocked, name + " should have been blocked!");
        check(msg.toLowerCase().contains(token.toLowerCase()), name + " error unexpected: " + msg);
        check(new File(preservedDir, "layout.json").isFile(), preservedDir + " vanished after failed extract of " + name);
    }

    private static Map<String, byte[]> validThemeFiles() {
        Map<String, byte[]> m = new LinkedHashMap<String, byte[]>();
        m.put("layout.json", VALID_LAYOUT.getBytes(StandardCharsets.UTF_8));
        m.put("manifest.json", "{\"manifestVersion\":1,\"theme\":{\"id\":\"autumn-ronin\",\"name\":\"Autumn Ronin\",\"category\":\"Anime\",\"revision\":2}}".getBytes(StandardCharsets.UTF_8));
        m.put("thumbnail.png", PNG_HDR);
        m.put("icons/home.svg", VALID_SVGREPO.getBytes(StandardCharsets.UTF_8));
        m.put("img/wall.jpg", JPG_HDR);
        m.put("anim/wave/frames.json", "{\"fps\":16,\"frames\":[\"f_0001.jpg\"]}".getBytes(StandardCharsets.UTF_8));
        m.put("anim/wave/f_0001.jpg", JPG_HDR);
        m.put("fonts/ui.ttf", TTF_HDR);
        return m;
    }

    private static Map<String, byte[]> withAdded(Map<String, byte[]> base, String k, byte[] v) {
        Map<String, byte[]> copy = new LinkedHashMap<String, byte[]>(base);
        copy.put(k, v);
        return copy;
    }

    private static void writeZip(File outZip, Map<String, byte[]> entries, int externalAttrForLast) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(outZip))) {
            int idx = 0;
            int total = entries.size();
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                idx++;
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
                if (idx == total && externalAttrForLast != -1) {
                    // Nothing via ZipOutputStream; handled right below on raw bytes if symlink requested
                }
            }
        }
        if (externalAttrForLast != -1) {
            patchLastCentralDirExternalAttr(outZip, externalAttrForLast);
        }
    }

    private static void patchLastCentralDirExternalAttr(File zipFile, int externalAttr) throws IOException {
        byte[] data = readAll(zipFile);
        int lastCd = -1;
        for (int i = 0; i <= data.length - 46; i++) {
            if (data[i] == 0x50 && data[i + 1] == 0x4B && data[i + 2] == 0x01 && data[i + 3] == 0x02) {
                lastCd = i;
            }
        }
        check(lastCd >= 0, "CD header not found");
        data[lastCd + 38] = (byte) (externalAttr & 0xFF);
        data[lastCd + 39] = (byte) ((externalAttr >>> 8) & 0xFF);
        data[lastCd + 40] = (byte) ((externalAttr >>> 16) & 0xFF);
        data[lastCd + 41] = (byte) ((externalAttr >>> 24) & 0xFF);
        try (FileOutputStream fos = new FileOutputStream(zipFile)) {
            fos.write(data);
        }
    }

    private static byte[] readAll(File f) throws IOException {
        try (FileInputStream fis = new FileInputStream(f); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static String sha256Hex(byte[] b) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : d) sb.append(String.format("%02x", x & 0xFF));
        return sb.toString();
    }

    private static void testTemperatureNormalizerCrossUnit() {
        // 1. Exact user-reported bug: Celsius car at 14.0°C where unpopulated Fahrenheit CAN byte decodes to -40.0°F
        Map<String, String> celsiusCar = new LinkedHashMap<String, String>();
        celsiusCar.put("outside_temp", "14.0");
        celsiusCar.put("outside_temp_f", "-40.0");
        TemperatureNormalizer.normalizeVehicleMap(celsiusCar);
        check("14".equals(celsiusCar.get("outside_temp")), "Expected outside_temp=14, got " + celsiusCar.get("outside_temp"));
        check("57".equals(celsiusCar.get("outside_temp_f")), "Expected outside_temp_f=57 for 14C, got " + celsiusCar.get("outside_temp_f"));

        // 2. Cold winter Celsius car at -38.0°C (climate.temp_unit=C) with unpopulated -40.0°F channel
        Map<String, String> winterCelsiusCar = new LinkedHashMap<String, String>();
        winterCelsiusCar.put("climate.temp_unit", "C");
        winterCelsiusCar.put("outside_temp", "-38.0");
        winterCelsiusCar.put("outside_temp_f", "-40.0");
        TemperatureNormalizer.normalizeVehicleMap(winterCelsiusCar);
        check("-38".equals(winterCelsiusCar.get("outside_temp")), "Expected -38C, got " + winterCelsiusCar.get("outside_temp"));
        check("-36".equals(winterCelsiusCar.get("outside_temp_f")), "Expected -36F for -38C, got " + winterCelsiusCar.get("outside_temp_f"));

        // 3. Genuine -40°C / -40°F extreme cold stays -40 in both
        Map<String, String> realMinus40 = new LinkedHashMap<String, String>();
        realMinus40.put("outside_temp", "-40.0");
        realMinus40.put("outside_temp_f", "-40.0");
        TemperatureNormalizer.normalizeVehicleMap(realMinus40);
        check("-40".equals(realMinus40.get("outside_temp")), "Expected -40C");
        check("-40".equals(realMinus40.get("outside_temp_f")), "Expected -40F");

        // 4. US Fahrenheit car at 73°F where Celsius state=255 or -40.0°C
        Map<String, String> usCar = new LinkedHashMap<String, String>();
        TemperatureNormalizer.resolveAmbientPair(-40.0f, 255, 73.0f, 113, "F", usCar);
        check("73".equals(usCar.get("outside_temp_f")), "Expected 73F, got " + usCar.get("outside_temp_f"));
        check("23".equals(usCar.get("outside_temp")), "Expected 23C for 73F, got " + usCar.get("outside_temp"));

        // 5. Cabin HVAC target temperature conversion (°C car <-> °F theme and vice versa)
        check(Math.round(TemperatureNormalizer.convertClimateTemp(21.5f, "C", "\u00B0F")) == 71,
                "Expected 21.5C -> 71F");
        check(Math.abs(TemperatureNormalizer.convertClimateTemp(72f, "F", "\u00B0C") - 22.0f) < 0.01f,
                "Expected 72F -> 22.0C");
        check(Math.abs(TemperatureNormalizer.convertClimateTemp(21.5f, "C", "") - 21.5f) < 0.01f,
                "Empty unit override must preserve car native unit");

        System.out.println("ok  TemperatureNormalizer: 14C/-40F bug -> 57F, US 73F -> 23C, real -40, & HVAC C<->F verified");
    }

    private static void testLegacyThemeBackwardsCompatibility(File tmpRoot) throws Exception {
        String legacyLayout = "{\n"
                + "  \"formatVersion\": 1,\n"
                + "  \"id\": \"legacy-v03-theme\",\n"
                + "  \"name\": \"Legacy v0.3 Theme\",\n"
                + "  \"author\": \"Pioneer\",\n"
                + "  \"version\": \"1.0.0\",\n"
                + "  \"background\": { \"type\": \"bitmap\", \"posterAsset\": \"media/old_bg.jpg\" },\n"
                + "  \"pages\": [\n"
                + "    {\n"
                + "      \"id\": \"pg1\",\n"
                + "      \"title\": \"Main\",\n"
                + "      \"layout\": \"grid\",\n"
                + "      \"paddingPx\": 20,\n"
                + "      \"children\": [\n"
                + "        { \"id\": \"w_clock\", \"type\": \"clock\" },\n"
                + "        {\n"
                + "          \"id\": \"w_ring\", \"kind\": \"ring_gauge\", \"telemetryKey\": \"hv_soc\",\n"
                + "          \"marginPx\": [12, 8],\n"
                + "          \"style\": { \"gradientEndColor\": \"#FF112233\", \"fontSizePx\": 28, \"animAsset\": \"anim/wave\", \"animFps\": 12 },\n"
                + "          \"action\": { \"type\": \"preset\", \"preset\": \"ev\" }\n"
                + "        },\n"
                + "        {\n"
                + "          \"id\": \"w_app\", \"kind\": \"tile\", \"title\": \"Nav\",\n"
                + "          \"action\": { \"type\": \"broadcast\", \"pkg\": \"com.example\", \"cls\": \".Main\", \"action\": \"com.example.ACT\", \"extraIntKey\": \"mode\", \"extraIntValue\": 2 }\n"
                + "        }\n"
                + "      ]\n"
                + "    }\n"
                + "  ]\n"
                + "}\n";

        Map<String, byte[]> legacyFiles = new LinkedHashMap<String, byte[]>();
        legacyFiles.put("layout.json", legacyLayout.getBytes(StandardCharsets.UTF_8));
        legacyFiles.put("manifest.json", "{\"manifestVersion\":1,\"theme\":{\"id\":\"legacy-v03-theme\",\"name\":\"Legacy v0.3 Theme\",\"studioVersion\":\"0.3.9\",\"revision\":1}}".getBytes(StandardCharsets.UTF_8));
        legacyFiles.put("thumbnail.jpg", JPG_HDR);
        legacyFiles.put("media/old_bg.jpg", JPG_HDR);
        legacyFiles.put("media/unused_old_wallpaper.jpg", JPG_HDR);
        legacyFiles.put("icons/music.svg", VALID_SVGREPO.getBytes(StandardCharsets.UTF_8));
        legacyFiles.put("anim/wave/frames.json", "{\"fps\":12,\"frames\":[\"f_0001.jpg\"]}".getBytes(StandardCharsets.UTF_8));
        legacyFiles.put("anim/wave/f_0001.jpg", JPG_HDR);

        File legacyZip = new File(tmpRoot, "legacy_v039.zip");
        writeZip(legacyZip, legacyFiles, -1);

        SafeThemeZipExtractor.ZipSummary sum = SafeThemeZipExtractor.inspectSummary(legacyZip, true);
        check(sum.error.isEmpty(), "Legacy ZIP summary failed: " + sum.error);
        check("legacy-v03-theme".equals(sum.id) && sum.thumbnailBytes != null, "Legacy ZIP summary metadata mismatch");

        File outDir = new File(tmpRoot, "legacy_extracted");
        SafeThemeZipExtractor.ExtractResult res = SafeThemeZipExtractor.extractSafely(legacyZip, outDir);
        com.gen5w.launcher.model.ThemePack pack = res.pack;
        check(pack != null && pack.formatVersion == 1, "Legacy formatVersion mismatch");
        check("media/old_bg.jpg".equals(pack.background.bitmapAsset), "Legacy posterAsset alias failed");
        check("pager".equals(pack.root.layout) && pack.root.children.size() == 1, "Legacy top-level pages conversion failed");
        com.gen5w.launcher.model.PanelSpec pg = (com.gen5w.launcher.model.PanelSpec) pack.root.children.get(0);
        check("Main".equals(pg.pageTitle) && pg.paddingPx[0] == 20 && pg.paddingPx[3] == 20, "Legacy panel padding/title failed");
        com.gen5w.launcher.model.WidgetSpec clock = (com.gen5w.launcher.model.WidgetSpec) pg.children.get(0);
        com.gen5w.launcher.model.WidgetSpec ring = (com.gen5w.launcher.model.WidgetSpec) pg.children.get(1);
        com.gen5w.launcher.model.WidgetSpec app = (com.gen5w.launcher.model.WidgetSpec) pg.children.get(2);
        check("clock".equals(clock.kind), "Legacy widget type->kind fallback failed");
        check("ring_gauge".equals(ring.kind) && "hv_soc".equals(ring.telemetryKey), "Legacy ring_gauge/hv_soc failed");
        check(ring.marginPx[0] == 12 && ring.marginPx[1] == 8 && ring.style.bgEndColor == 0xFF112233
                && Math.round(ring.style.titleSizePx) == 28 && "anim/wave".equals(ring.style.bgAnimAsset)
                && ring.style.bgAnimFps == 12 && "ev".equals(ring.action.cmd), "Legacy style/preset aliases failed");
        check("com.example".equals(app.action.pkg) && ".Main".equals(app.action.cls)
                && "com.example.ACT".equals(app.action.actionName)
                && "mode".equals(app.action.extraKey) && "int".equals(app.action.extraType)
                && "2".equals(app.action.extraVal), "Legacy action aliases failed");
        check(new File(outDir, "media/unused_old_wallpaper.jpg").isFile()
                && new File(outDir, "icons/music.svg").isFile(), "Extra assets in legacy ZIP should still extract safely");
        System.out.println("ok  Backwards compatibility verified for legacy v0.1-v0.4.x ThemePack JSON & pre-v0.5.0 ZIPs");
    }

    private static void testNowPlayingNormalizationAndBitmasks(File tmpRoot) throws Exception {
        // 1. Idle state defaults cleanly
        NowPlayingNormalizer.State st = NowPlayingNormalizer.State.IDLE;
        Map<String, String> idleMap = st.toTelemetryMap(1000L);
        check("Not Playing".equals(idleMap.get("media.title")), "Idle title mismatch");
        check("IDLE".equals(idleMap.get("media.state")), "Idle state mismatch");
        check("0".equals(idleMap.get("media.playing")), "Idle playing flag mismatch");

        // 2. Full CarPlay update with raw artwork bytes & millisecond timing
        Map<String, Object> cpExtras = new LinkedHashMap<String, Object>();
        cpExtras.put("filename", "Midnight City");
        cpExtras.put("artist_name", "M83");
        cpExtras.put("playstate", Integer.valueOf(1));
        cpExtras.put("audio_current_time", Long.valueOf(60_000L));
        cpExtras.put("audio_total_time", Long.valueOf(240_000L));
        cpExtras.put("artwork_raw_image", JPG_HDR);
        st = NowPlayingNormalizer.applyBroadcast(st, "com.hkmc.dipoaudio.widgetupdate", cpExtras, 10_000L);
        Map<String, String> cpMap = st.toTelemetryMap(10_000L);
        check("CarPlay".equals(cpMap.get("media.source")) && "carplay".equals(cpMap.get("media.source_id")), "CarPlay source mismatch");
        check("Midnight City".equals(cpMap.get("media.title")) && "M83".equals(cpMap.get("media.artist")), "CarPlay meta mismatch");
        check("1".equals(cpMap.get("media.playing")) && "PLAYING".equals(cpMap.get("media.state")), "CarPlay playing state mismatch");
        check("1:00".equals(cpMap.get("media.elapsed")) && "4:00".equals(cpMap.get("media.duration")) && "25".equals(cpMap.get("media.progress")),
                "CarPlay time/progress mismatch: " + cpMap);
        check(st.hasArtwork && st.artworkChanged && st.artworkRawBytes == JPG_HDR, "CarPlay raw artwork missing");

        // 3. Partial OEM update_key=0x08 (MASK_CUR_TIME only) must update elapsed time WITHOUT wiping title/artist/art
        Map<String, Object> partialTick = new LinkedHashMap<String, Object>();
        partialTick.put("update_key", Integer.valueOf(NowPlayingNormalizer.MASK_CUR_TIME));
        partialTick.put("audio_current_time", Long.valueOf(120_000L));
        partialTick.put("filename", ""); // OEM sends empty defaults for unmasked extras!
        partialTick.put("artwork_raw_image", null);
        st = NowPlayingNormalizer.applyBroadcast(st, "com.hkmc.dipoaudio.widgetupdate", partialTick, 70_000L);
        Map<String, String> tickMap = st.toTelemetryMap(70_000L);
        check("Midnight City".equals(tickMap.get("media.title")) && "M83".equals(tickMap.get("media.artist")),
                "Partial update_key wiped title/artist!");
        check(st.hasArtwork && st.artworkRawBytes == JPG_HDR && !st.artworkChanged,
                "Partial update_key wiped existing album art!");
        check("2:00".equals(tickMap.get("media.elapsed")) && "50".equals(tickMap.get("media.progress")),
                "Partial update_key failed to advance elapsed time");

        // 4. Smooth 1s interpolation while playing, and stops advancing when paused
        Map<String, String> interpMap = st.toTelemetryMap(72_000L);
        check("2:02".equals(interpMap.get("media.elapsed")), "Smooth interpolation mismatch: " + interpMap.get("media.elapsed"));

        Map<String, Object> pauseEx = new LinkedHashMap<String, Object>();
        pauseEx.put("update_key", Integer.valueOf(NowPlayingNormalizer.MASK_PLAYSTATE));
        pauseEx.put("playstate", Integer.valueOf(0));
        st = NowPlayingNormalizer.applyBroadcast(st, "com.hkmc.dipoaudio.widgetupdate", pauseEx, 72_000L);
        check("PAUSED".equals(st.toTelemetryMap(75_000L).get("media.state")) && "0".equals(st.toTelemetryMap(75_000L).get("media.playing")),
                "Pause update_key failed");

        // 5. FM Radio, SiriusXM, Sounds of Nature, Bluetooth device fallback, & Spotify
        Map<String, Object> fmEx = new LinkedHashMap<String, Object>();
        fmEx.put("radio_mode", "FM1");
        fmEx.put("frq_total", Float.valueOf(98.7f));
        fmEx.put("broad_name", "KOST");
        fmEx.put("pty_name", "Pop");
        fmEx.put("HDradio_num", Integer.valueOf(1));
        st = NowPlayingNormalizer.applyBroadcast(st, "com.hkmc.radio.widgetupdate", fmEx, 80_000L);
        Map<String, String> fmMap = st.toTelemetryMap(80_000L);
        check("98.7 FM HD1".equals(fmMap.get("media.title")) && "KOST \u2022 Pop".equals(fmMap.get("media.artist"))
                && "FM Radio".equals(fmMap.get("media.source")) && "LIVE".equals(fmMap.get("media.elapsed")) && !st.hasArtwork,
                "FM Radio normalization mismatch: " + fmMap);

        Map<String, Object> sxmEx = new LinkedHashMap<String, Object>();
        sxmEx.put("title_name", "Titanium");
        sxmEx.put("artist_name", "David Guetta");
        sxmEx.put("channel_name", "BPM");
        sxmEx.put("channel_no", Integer.valueOf(51));
        st = NowPlayingNormalizer.applyBroadcast(st, "com.hkmc.sxmradio.widgetupdate", sxmEx, 85_000L);
        Map<String, String> sxmMap = st.toTelemetryMap(85_000L);
        check("Titanium".equals(sxmMap.get("media.title")) && "David Guetta \u2022 CH 51 BPM".equals(sxmMap.get("media.artist"))
                && "SiriusXM".equals(sxmMap.get("media.source")), "SiriusXM normalization mismatch: " + sxmMap);

        Map<String, Object> natEx = new LinkedHashMap<String, Object>();
        natEx.put("title", "forest");
        natEx.put("playstate", Integer.valueOf(1));
        st = NowPlayingNormalizer.applyBroadcast(st, "com.hkmc.nature_sound.widgetupdate", natEx, 90_000L);
        check("Lively Forest".equals(st.toTelemetryMap(90_000L).get("media.title")), "Nature sound humanization mismatch");

        Map<String, Object> spotEx = new LinkedHashMap<String, Object>();
        spotEx.put("track", "Starboy");
        spotEx.put("artist", "The Weeknd");
        spotEx.put("playing", Boolean.TRUE);
        spotEx.put("length", Long.valueOf(230_000L));
        spotEx.put("playbackPosition", Long.valueOf(115_000L));
        st = NowPlayingNormalizer.applyBroadcast(st, "com.spotify.music.metadatachanged", spotEx, 95_000L);
        Map<String, String> spotMap = st.toTelemetryMap(95_000L);
        check("Spotify".equals(spotMap.get("media.source")) && "Starboy".equals(spotMap.get("media.title")) && "50".equals(spotMap.get("media.progress")),
                "Spotify broadcast normalization mismatch: " + spotMap);

        // 6. Verify SafeThemeZipExtractor accepts Now Playing theme bundles (media.art + media_* preset actions)
        String mediaThemeJson = "{\n"
                + "  \"formatVersion\": 2,\n"
                + "  \"id\": \"np-test-theme\",\n"
                + "  \"name\": \"NP Test\",\n"
                + "  \"root\": {\n"
                + "    \"id\": \"r\", \"type\": \"panel\", \"layout\": \"flex_row\",\n"
                + "    \"children\": [\n"
                + "      {\"id\": \"art\", \"kind\": \"image\", \"telemetryKey\": \"media.art\", \"icon\": \"icons/disc.svg\", \"scaleType\": \"cover\", \"action\": {\"type\": \"preset\", \"cmd\": \"media_open\"}},\n"
                + "      {\"id\": \"play\", \"kind\": \"icon\", \"telemetryKey\": \"media.playing\", \"icon\": \"icons/play.svg\", \"action\": {\"type\": \"preset\", \"cmd\": \"media_play_pause\"}}\n"
                + "    ]\n"
                + "  }\n"
                + "}\n";
        Map<String, byte[]> npFiles = new LinkedHashMap<String, byte[]>();
        npFiles.put("layout.json", mediaThemeJson.getBytes(StandardCharsets.UTF_8));
        npFiles.put("icons/disc.svg", VALID_SVGREPO.getBytes(StandardCharsets.UTF_8));
        npFiles.put("icons/play.svg", VALID_SVGREPO.getBytes(StandardCharsets.UTF_8));
        File npZip = new File(tmpRoot, "np_theme.zip");
        writeZip(npZip, npFiles, -1);
        SafeThemeZipExtractor.ExtractResult npExtracted = SafeThemeZipExtractor.extractSafely(npZip, new File(tmpRoot, "np_out"));
        check(npExtracted.pack != null && "np-test-theme".equals(npExtracted.pack.id), "Now Playing ZIP failed SafeThemeZipExtractor");
        System.out.println("ok  NowPlayingNormalizer bitmasks, Radio/SXM/CarPlay/Spotify metadata & ZIP compatibility verified");
    }

    private static void testAppSearchMatcher() {
        check(AppSearchMatcher.isSlotQuery("slot:1"), "slot:1 should be recognized as slot");
        check(AppSearchMatcher.isSlotQuery("  SLOT:nemesis_top  "), "case-insensitive slot should be recognized");
        check(!AppSearchMatcher.isSlotQuery("Battery Watchdog"), "plain app name is not a slot");
        check("nemesis_top".equals(AppSearchMatcher.slotDisplayName("slot:nemesis_top")), "slotDisplayName mismatch");

        int exactPkg = AppSearchMatcher.scoreCandidate(
                "com.nemesis.batterywatchdog", "Battery Watchdog", "Battery Watchdog",
                "nemesis.batterywatchdog", "com.nemesis.batterywatchdog", "com.nemesis.batterywatchdog.MainActivity", "");
        int exactMod = AppSearchMatcher.scoreCandidate(
                "nemesis.batterywatchdog", "Battery Watchdog", "Battery Watchdog",
                "nemesis.batterywatchdog", "com.nemesis.batterywatchdog", "com.nemesis.batterywatchdog.MainActivity", "");
        int exactLbl = AppSearchMatcher.scoreCandidate(
                "battery watchdog", "Battery Watchdog", "Battery Watchdog",
                "nemesis.batterywatchdog", "com.nemesis.batterywatchdog", "com.nemesis.batterywatchdog.MainActivity", "");
        int compact = AppSearchMatcher.scoreCandidate(
                "batterywatchdog", "Battery Watchdog", "Battery Watchdog",
                "", "com.example.bw", ".Main", "");
        int starts = AppSearchMatcher.scoreCandidate(
                "precond", "Precondition", "Precondition",
                "", "com.paytondev.precondition", ".MainActivity", "");
        int contains = AppSearchMatcher.scoreCandidate(
                "watchdog", "Battery Watchdog", "Battery Watchdog",
                "", "com.example.other", ".Main", "");
        int miss = AppSearchMatcher.scoreCandidate(
                "spotify", "Battery Watchdog", "Battery Watchdog",
                "nemesis.batterywatchdog", "com.nemesis.batterywatchdog", ".MainActivity", "");

        check(exactPkg == AppSearchMatcher.SCORE_EXACT_ID, "Exact package score expected 1000, got " + exactPkg);
        check(exactMod == AppSearchMatcher.SCORE_EXACT_ID, "Exact NEMESIS modId score expected 1000, got " + exactMod);
        check(exactLbl == AppSearchMatcher.SCORE_EXACT_LABEL, "Exact label score expected 920, got " + exactLbl);
        check(compact == AppSearchMatcher.SCORE_EXACT_COMPACT, "Compact label score expected 840, got " + compact);
        check(starts == AppSearchMatcher.SCORE_STARTS_WITH, "Starts-with score expected 680, got " + starts);
        check(contains == AppSearchMatcher.SCORE_CONTAINS, "Contains score expected 420, got " + contains);
        check(miss == 0, "Unrelated app must score 0, got " + miss);
        check(exactPkg > exactLbl && exactLbl > compact && compact > starts && starts > contains,
                "Priority ordering violated");

        int multiExact = AppSearchMatcher.scoreCandidateMulti(
                "Warmup, com.paytondev.precondition", "Precondition", "Precondition",
                "", "com.paytondev.precondition", ".MainActivity", "");
        check(multiExact >= AppSearchMatcher.SCORE_EXACT_ID, "Comma-separated fallback package should match with exact score");
        System.out.println("ok  AppSearchMatcher ranking (exact ID/pkg > label > compact > starts-with > contains, slots & fallbacks) verified");
    }

    private static void testDriverProfileNormalizer() {
        DriverProfileNormalizer.ProfileInfo d1 = DriverProfileNormalizer.normalize(
                1, Boolean.TRUE, Boolean.FALSE, Boolean.FALSE, Boolean.FALSE, "Alex", "Driver 1");
        check(d1.isValid() && "driver1".equals(d1.key) && "1".equals(d1.id) && "Alex".equals(d1.name),
                "Driver 1 custom name failed: " + d1.key + "/" + d1.name);

        DriverProfileNormalizer.ProfileInfo d2Sentinel = DriverProfileNormalizer.normalize(
                2, Boolean.FALSE, Boolean.TRUE, Boolean.FALSE, Boolean.FALSE, "U1N2K3N4O5W6N", "Driver 2");
        check(d2Sentinel.isValid() && "driver2".equals(d2Sentinel.key) && "Driver 2".equals(d2Sentinel.name),
                "HKMC sentinel fallback failed: " + d2Sentinel.name);

        DriverProfileNormalizer.ProfileInfo guest = DriverProfileNormalizer.normalize(
                0, Boolean.FALSE, Boolean.FALSE, Boolean.TRUE, Boolean.FALSE, null, "");
        check(guest.isValid() && "guest".equals(guest.key) && "Guest".equals(guest.name),
                "Guest fallback failed: " + guest.key + "/" + guest.name);

        DriverProfileNormalizer.ProfileInfo noUser = DriverProfileNormalizer.normalize(
                1, Boolean.TRUE, Boolean.FALSE, Boolean.FALSE, Boolean.TRUE, "Alex", "Driver 1");
        check(!noUser.isValid(), "isNoUserState=true must not produce a valid profile key");

        DriverProfileNormalizer.ProfileInfo offline = DriverProfileNormalizer.normalize(
                null, null, null, null, null, null, null);
        check(!offline.isValid(), "Offline/null Binder response must not produce a valid profile key");
        check(!DriverProfileNormalizer.isValidProfileKey("--") && !DriverProfileNormalizer.isValidProfileKey("unknown"),
                "Placeholder keys must be rejected");
        System.out.println("ok  DriverProfileNormalizer (Driver1/2/Guest, HKMC sentinel, noUserState & null safety) verified");
    }

    private static void testCarTemperaturePreferenceEnforcement() {
        check(TemperatureNormalizer.resolveCarCelsius("C", false), "Car unit C must force Celsius");
        check(!TemperatureNormalizer.resolveCarCelsius("F", true), "Car unit F must force Fahrenheit");
        check(TemperatureNormalizer.resolveCarCelsius("--", true), "Missing car unit must fall back to theme C");
        check(!TemperatureNormalizer.resolveCarCelsius(null, false), "Null car unit must fall back to theme F");

        check("\u00B0C".equals(TemperatureNormalizer.normalizeTempUnitSuffix("", true)), "Blank unit on C car -> °C");
        check("\u00B0F".equals(TemperatureNormalizer.normalizeTempUnitSuffix("", false)), "Blank unit on F car -> °F");
        check("\u00B0C".equals(TemperatureNormalizer.normalizeTempUnitSuffix("\u00B0F", true)), "Hardcoded °F on C car -> °C");
        check("\u00B0F".equals(TemperatureNormalizer.normalizeTempUnitSuffix("\u00B0C", false)), "Hardcoded °C on F car -> °F");
        check(" \u00B0C".equals(TemperatureNormalizer.normalizeTempUnitSuffix(" \u00B0F", true)), "Spaced °F on C car -> spaced °C");
        check("C".equals(TemperatureNormalizer.normalizeTempUnitSuffix("F", true)), "Bare F on C car -> C");
        check("F".equals(TemperatureNormalizer.normalizeTempUnitSuffix("C", false)), "Bare C on F car -> F");
        check("\u00B0".equals(TemperatureNormalizer.normalizeTempUnitSuffix("\u00B0", true)), "Degree-only ° must be preserved on C car");
        check("\u00B0".equals(TemperatureNormalizer.normalizeTempUnitSuffix("\u00B0", false)), "Degree-only ° must be preserved on F car");

        check("EXT 14\u00B0C".equals(TemperatureNormalizer.normalizeTempTemplateOutput("EXT 14\u00B0F", true)), "Template °F on C car -> °C");
        check("EXT 57\u00B0F".equals(TemperatureNormalizer.normalizeTempTemplateOutput("EXT 57\u00B0C", false)), "Template °C on F car -> °F");
        check("14\u00B0C".equals(TemperatureNormalizer.normalizeTempTemplateOutput("14\u00B0C\u00B0F", true)), "Duplicate °C°F collapsed -> °C");
        check("14\u00B0".equals(TemperatureNormalizer.normalizeTempTemplateOutput("14\u00B0", true)), "Template degree-only ° preserved");

        double[] ambC = TemperatureNormalizer.alignTempBounds("outside_temp_f", -20.0, 120.0, true);
        check(Math.abs(ambC[0] - (-28.89)) < 0.1 && Math.abs(ambC[1] - 48.89) < 0.1,
                "outside_temp_f [-20,120] on C car mismatch: " + Arrays.toString(ambC));
        double[] packF = TemperatureNormalizer.alignTempBounds("hv.battery_temp_min", -20.0, 60.0, false);
        check(Math.abs(packF[0] - (-4.0)) < 0.1 && Math.abs(packF[1] - 140.0) < 0.1,
                "hv.battery_temp_min [-20,60] on F car mismatch: " + Arrays.toString(packF));
        double[] hvacC = TemperatureNormalizer.alignTempBounds("climate.driver_temp", 60.0, 90.0, true);
        check(Math.abs(hvacC[0] - 15.56) < 0.1 && Math.abs(hvacC[1] - 32.22) < 0.1,
                "climate.driver_temp [60,90] on C car mismatch: " + Arrays.toString(hvacC));
        double[] sameC = TemperatureNormalizer.alignTempBounds("outside_temp", -30.0, 50.0, true);
        check(Math.abs(sameC[0] - (-30.0)) < 0.01 && Math.abs(sameC[1] - 50.0) < 0.01,
                "outside_temp [-30,50] on C car should stay unchanged: " + Arrays.toString(sameC));
        System.out.println("ok  Car temperature preference enforcement (unit suffix, templates & gauge bounds) verified");
    }

    private static void testCarDistanceUnitPreferenceEnforcement() {
        // 1. Display unit follows car distance.unit ("km" / "mi"), falling back cleanly when "--"
        check(!com.gen5w.launcher.model.DistanceUnitNormalizer.shouldUseMilesForDisplay("speed_mph", "mph", "km", true),
                "km car must override speed_mph/mph display to km/h");
        check(com.gen5w.launcher.model.DistanceUnitNormalizer.shouldUseMilesForDisplay("speed_kmh", "km/h", "mi", false),
                "mi car must override speed_kmh/km/h display to mph");
        check(!com.gen5w.launcher.model.DistanceUnitNormalizer.shouldUseMilesForDisplay("odometer_mi", "mi", "km", true),
                "km car must override odometer_mi to km");
        check(com.gen5w.launcher.model.DistanceUnitNormalizer.shouldUseMilesForDisplay("hv.range_km", "km", "mi", false),
                "mi car must override hv.range_km to mi");
        check(com.gen5w.launcher.model.DistanceUnitNormalizer.shouldUseMilesForDisplay("speed_mph", "", "--", false),
                "Unavailable distance.unit must preserve speed_mph fallback");
        check(!com.gen5w.launcher.model.DistanceUnitNormalizer.shouldUseMilesForDisplay("speed_kmh", "", "--", true),
                "Unavailable distance.unit must preserve speed_kmh fallback");
        check(com.gen5w.launcher.model.DistanceUnitNormalizer.shouldUseMilesForDisplay("speed", "", "--", true),
                "Unavailable distance.unit must fall back to preferMph");

        // 2. visibleWhen rules MUST preserve explicit speed_mph / speed_kmh / odometer_mi / hv.range_km units!
        check(com.gen5w.launcher.model.DistanceUnitNormalizer.shouldUseMilesForRule("speed_mph", "km", false),
                "Rule speed_mph must ALWAYS evaluate in mph even on a km car");
        check(!com.gen5w.launcher.model.DistanceUnitNormalizer.shouldUseMilesForRule("speed_kmh", "mi", true),
                "Rule speed_kmh must ALWAYS evaluate in km/h even on a mi car");
        check(com.gen5w.launcher.model.DistanceUnitNormalizer.shouldUseMilesForRule("odometer_mi", "km", false),
                "Rule odometer_mi must ALWAYS evaluate in miles");
        check(!com.gen5w.launcher.model.DistanceUnitNormalizer.shouldUseMilesForRule("hv.range_km", "mi", true),
                "Rule hv.range_km must ALWAYS evaluate in km");
        check(!com.gen5w.launcher.model.DistanceUnitNormalizer.shouldUseMilesForRule("speed", "km", true),
                "Generic rule key speed follows car distance.unit=km");
        check(com.gen5w.launcher.model.DistanceUnitNormalizer.shouldUseMilesForRule("speed", "mi", false),
                "Generic rule key speed follows car distance.unit=mi");

        // 3. Unit suffix normalization
        check(" km/h".equals(com.gen5w.launcher.model.DistanceUnitNormalizer.normalizeSpeedUnitSuffix("", false)), "Blank speed suffix on km car -> ' km/h'");
        check(" mph".equals(com.gen5w.launcher.model.DistanceUnitNormalizer.normalizeSpeedUnitSuffix("", true)), "Blank speed suffix on mi car -> ' mph'");
        check(" km/h".equals(com.gen5w.launcher.model.DistanceUnitNormalizer.normalizeSpeedUnitSuffix("mph", false)), "Hardcoded mph on km car -> ' km/h'");
        check(" KM/H".equals(com.gen5w.launcher.model.DistanceUnitNormalizer.normalizeSpeedUnitSuffix("MPH", false)), "Uppercase MPH on km car -> ' KM/H'");
        check(" mph".equals(com.gen5w.launcher.model.DistanceUnitNormalizer.normalizeSpeedUnitSuffix("km/h", true)), "Hardcoded km/h on mi car -> ' mph'");
        check(" km".equals(com.gen5w.launcher.model.DistanceUnitNormalizer.normalizeDistanceUnitSuffix("mi", false)), "Hardcoded mi on km car -> ' km'");
        check(" MI".equals(com.gen5w.launcher.model.DistanceUnitNormalizer.normalizeDistanceUnitSuffix("KM", true)), "Uppercase KM on mi car -> ' MI'");

        // 4. Template normalization (no double units, no corrupting 'min' / 'climate')
        check("56 km/h".equals(com.gen5w.launcher.model.DistanceUnitNormalizer.normalizeTemplateOutput("56 km/h mph", true, false, false)),
                "Duplicate speed template suffix collapsed on km car");
        check("35 mph".equals(com.gen5w.launcher.model.DistanceUnitNormalizer.normalizeTemplateOutput("35 mph km/h", true, false, true)),
                "Duplicate speed template suffix collapsed on mi car");
        check("Range 320 km (12 min)".equals(com.gen5w.launcher.model.DistanceUnitNormalizer.normalizeTemplateOutput("Range 320 km mi (12 min)", false, true, false)),
                "Distance template normalizes mi->km without touching 'min'");

        // 5. Gauge bounds alignment
        double[] spdKm = com.gen5w.launcher.model.DistanceUnitNormalizer.alignBounds("speed_mph", "mph", 0.0, 120.0, true, "km");
        check(Math.abs(spdKm[0]) < 0.01 && Math.abs(spdKm[1] - 193.12) < 0.1,
                "speed_mph [0,120] on km car mismatch: " + Arrays.toString(spdKm));
        double[] rngMi = com.gen5w.launcher.model.DistanceUnitNormalizer.alignBounds("hv.range_km", "km", 0.0, 500.0, false, "mi");
        check(Math.abs(rngMi[0]) < 0.01 && Math.abs(rngMi[1] - 310.69) < 0.1,
                "hv.range_km [0,500] on mi car mismatch: " + Arrays.toString(rngMi));
        double[] sameSpd = com.gen5w.launcher.model.DistanceUnitNormalizer.alignBounds("speed_mph", "mph", 0.0, 120.0, true, "mi");
        check(Math.abs(sameSpd[1] - 120.0) < 0.01, "Same-unit speed bounds must stay unchanged");
        System.out.println("ok  Car distance.unit preference enforcement (display, rule preservation, suffixes, templates & bounds) verified");
    }

    private static void testSwipeEnabledAndVisibilitySchemaParsing() throws Exception {
        String json = "{\n"
                + "  \"formatVersion\": 2,\n"
                + "  \"id\": \"cond-swipe-test\",\n"
                + "  \"name\": \"Conditional & Swipe Test\",\n"
                + "  \"root\": {\n"
                + "    \"id\": \"root_pager\", \"type\": \"panel\", \"layout\": \"pager\",\n"
                + "    \"children\": [\n"
                + "      {\n"
                + "        \"id\": \"pg_main\", \"type\": \"panel\", \"layout\": \"grid\", \"pageTitle\": \"Main\",\n"
                + "        \"children\": [\n"
                + "          { \"id\": \"w_default\", \"kind\": \"tile\", \"title\": \"Always\" },\n"
                + "          { \"id\": \"w_park\", \"kind\": \"icon\", \"icon\": \"icons/home.svg\", \"visibleWhen\": \"gear.park == PARK\" },\n"
                + "          { \"id\": \"w_collapse\", \"kind\": \"text\", \"title\": \"Warn\", \"visibleWhen\": \"door.any_open\", \"hideMode\": \"collapse\" },\n"
                + "          { \"id\": \"w_nulls\", \"kind\": \"tile\", \"title\": \"NullSafe\", \"visibleWhen\": null, \"hideMode\": null }\n"
                + "        ]\n"
                + "      },\n"
                + "      {\n"
                + "        \"id\": \"pg_hidden\", \"type\": \"panel\", \"layout\": \"flex_col\", \"pageTitle\": \"Climate\",\n"
                + "        \"swipeEnabled\": false,\n"
                + "        \"visibleWhen\": \"climate.on\",\n"
                + "        \"hideMode\": \"collapse\",\n"
                + "        \"children\": []\n"
                + "      },\n"
                + "      {\n"
                + "        \"id\": \"pg_null_swipe\", \"type\": \"panel\", \"layout\": \"flex_row\", \"pageTitle\": \"Media\",\n"
                + "        \"swipeEnabled\": null,\n"
                + "        \"children\": []\n"
                + "      }\n"
                + "    ]\n"
                + "  }\n"
                + "}\n";
        com.gen5w.launcher.model.ThemePack pack = com.gen5w.launcher.model.ThemePack.fromJson(json, "test", "");
        check(pack != null && pack.root != null && pack.root.children.size() == 3, "Expected 3 pages");
        com.gen5w.launcher.model.PanelSpec pgMain = (com.gen5w.launcher.model.PanelSpec) pack.root.children.get(0);
        com.gen5w.launcher.model.PanelSpec pgHidden = (com.gen5w.launcher.model.PanelSpec) pack.root.children.get(1);
        com.gen5w.launcher.model.PanelSpec pgNullSwipe = (com.gen5w.launcher.model.PanelSpec) pack.root.children.get(2);

        check(pgMain.swipeEnabled, "Default swipeEnabled must be true");
        check(!pgHidden.swipeEnabled, "Explicit swipeEnabled:false must parse as false");
        check(pgNullSwipe.swipeEnabled, "Null swipeEnabled must default to true");
        check("climate.on".equals(pgHidden.visibleWhen) && "collapse".equals(pgHidden.hideMode),
                "Panel visibleWhen/hideMode mismatch");

        com.gen5w.launcher.model.WidgetSpec wDef = (com.gen5w.launcher.model.WidgetSpec) pgMain.children.get(0);
        com.gen5w.launcher.model.WidgetSpec wPark = (com.gen5w.launcher.model.WidgetSpec) pgMain.children.get(1);
        com.gen5w.launcher.model.WidgetSpec wCol = (com.gen5w.launcher.model.WidgetSpec) pgMain.children.get(2);
        com.gen5w.launcher.model.WidgetSpec wNulls = (com.gen5w.launcher.model.WidgetSpec) pgMain.children.get(3);

        check("".equals(wDef.visibleWhen) && "hidden".equals(wDef.hideMode), "Widget default visibleWhen/hideMode mismatch");
        check("gear.park == PARK".equals(wPark.visibleWhen) && "hidden".equals(wPark.hideMode), "Widget visibleWhen default hideMode mismatch");
        check("door.any_open".equals(wCol.visibleWhen) && "collapse".equals(wCol.hideMode), "Widget collapse hideMode mismatch");
        check("".equals(wNulls.visibleWhen) && "hidden".equals(wNulls.hideMode), "Null visibleWhen/hideMode must stay default (not literal 'null')");
        System.out.println("ok  ThemePack schema parsing verified for swipeEnabled, visibleWhen, and hideMode (incl. null safety)");
    }

    private static void testLiveMapAndDayNightSchemaParsing() throws Exception {
        String json = "{\n"
                + "  \"formatVersion\": 2,\n"
                + "  \"id\": \"livemap-daynight-test\",\n"
                + "  \"name\": \"Live Map Day/Night Test\",\n"
                + "  \"background\": {\n"
                + "    \"type\": \"gradient\",\n"
                + "    \"primaryColor\": \"#FF070C14\",\n"
                + "    \"secondaryColor\": \"#FF0F2038\",\n"
                + "    \"accentColor\": \"#FF1E6B9E\",\n"
                + "    \"secondaryAccentColor\": \"#FF164E63\",\n"
                + "    \"dimColor\": \"#48060B12\",\n"
                + "    \"bitmapAsset\": \"img/bg_night.jpg\",\n"
                + "    \"framesDir\": \"anim/night\",\n"
                + "    \"gifAsset\": \"anim/night.gif\",\n"
                + "    \"videoAsset\": \"media/night.mp4\",\n"
                + "    \"day\": {\n"
                + "      \"primaryColor\": \"#FFEFF6FF\",\n"
                + "      \"secondaryColor\": \"#FFDBEAFE\",\n"
                + "      \"accentColor\": \"#FF0284C7\",\n"
                + "      \"secondaryAccentColor\": \"#FF38BDF8\",\n"
                + "      \"dimColor\": \"#18FFFFFF\",\n"
                + "      \"bitmapAsset\": \"img/bg_day.jpg\",\n"
                + "      \"framesDir\": \"anim/day\",\n"
                + "      \"gifAsset\": \"anim/day.gif\",\n"
                + "      \"videoAsset\": \"media/day.mp4\"\n"
                + "    }\n"
                + "  },\n"
                + "  \"root\": {\n"
                + "    \"id\": \"r\", \"type\": \"panel\", \"layout\": \"flex_row\",\n"
                + "    \"style\": { \"bgColor\": \"#CC111827\", \"bgAnimAsset\": \"anim/card_night\", \"bgDimAlpha\": 90 },\n"
                + "    \"day\": { \"style\": { \"bgColor\": \"#EEF8FAFC\", \"bgBitmapAsset\": \"img/card_day.png\", \"bgDimAlpha\": 20 } },\n"
                + "    \"children\": [\n"
                + "      {\n"
                + "        \"id\": \"m_car\", \"kind\": \"live_map\", \"mapSource\": \"car\",\n"
                + "        \"bitmapAsset\": \"img/map_fb_night.png\", \"icon\": \"icons/moon.svg\",\n"
                + "        \"style\": {\n"
                + "          \"bgColor\": \"#FF0A0F1A\", \"textColor\": \"#FFF1F5F9\",\n"
                + "          \"phoneColorMatrix\": [1,0,0,0,0, 0,1,0,0,0, 0,0,1,0,0, 0,0,0,1,0],\n"
                + "          \"phoneDayColorMatrix\": [0.9,0,0,0,10, 0,0.9,0,0,10, 0,0,0.9,0,10, 0,0,0,1,0],\n"
                + "          \"carColorMatrix\": [0.8,0,0,0,0, 0,0.9,0,0,0, 0,0,1.1,0,0, 0,0,0,1,0],\n"
                + "          \"carDayColorMatrix\": [1.05,0,0,0,5, 0,1.05,0,0,5, 0,0,1.0,0,0, 0,0,0,1,0],\n"
                + "          \"mapMask\": \"img/mask_night.png\", \"mapMaskCar\": \"img/mask_car_night.png\"\n"
                + "        },\n"
                + "        \"day\": {\n"
                + "          \"bitmapAsset\": \"img/map_fb_day.png\", \"icon\": \"icons/sun.svg\",\n"
                + "          \"style\": { \"bgColor\": \"#FFFFFFFF\", \"textColor\": \"#FF0F172A\", \"mapMask\": \"img/mask_day.png\", \"mapMaskCar\": \"img/mask_car_day.png\" }\n"
                + "        }\n"
                + "      },\n"
                + "      {\n"
                + "        \"id\": \"m_phone\", \"kind\": \"live_map\", \"mapSource\": \"phone\", \"scaleType\": \"fit\",\n"
                + "        \"day\": { \"bitmapAsset\": \"img/phone_fb_day_only.png\" }\n"
                + "      },\n"
                + "      {\n"
                + "        \"id\": \"m_auto\", \"kind\": \"live_map\",\n"
                + "        \"style\": { \"carColorMatrix\": [1,0,0] }\n"
                + "      }\n"
                + "    ]\n"
                + "  }\n"
                + "}\n";

        com.gen5w.launcher.model.ThemePack pack = com.gen5w.launcher.model.ThemePack.fromJson(json, "test", "");
        check(pack.hasDayLook(), "ThemePack must report hasDayLook()==true");
        check(!pack.isDay(), "ThemePack must start in night mode");

        // Verify night background & root panel
        check(pack.background.primaryColor == 0xFF070C14 && "img/bg_night.jpg".equals(pack.background.bitmapAsset)
                && "anim/night".equals(pack.background.framesDir) && "anim/night.gif".equals(pack.background.gifAsset)
                && "media/night.mp4".equals(pack.background.videoAsset), "Night background mismatch");
        check(pack.root.hasDayBgMedia(), "Root panel must report hasDayBgMedia()==true");
        check("anim/card_night".equals(pack.root.style.bgAnimAsset) && pack.root.style.bgDimAlpha == 90,
                "Root night bg media mismatch");

        com.gen5w.launcher.model.WidgetSpec mCar = (com.gen5w.launcher.model.WidgetSpec) pack.root.children.get(0);
        com.gen5w.launcher.model.WidgetSpec mPhone = (com.gen5w.launcher.model.WidgetSpec) pack.root.children.get(1);
        com.gen5w.launcher.model.WidgetSpec mAuto = (com.gen5w.launcher.model.WidgetSpec) pack.root.children.get(2);

        check("live_map".equals(mCar.kind) && "car".equals(mCar.mapSource) && "cover".equals(mCar.scaleType),
                "live_map defaults/mapSource mismatch: " + mCar.mapSource + "/" + mCar.scaleType);
        check("phone".equals(mPhone.mapSource) && "fit".equals(mPhone.scaleType),
                "phone live_map scaleType/mapSource mismatch");
        check("auto".equals(mAuto.mapSource) && "cover".equals(mAuto.scaleType),
                "auto live_map default mismatch");
        check(mCar.style.phoneColorMatrix != null && mCar.style.phoneColorMatrix.length == 20
                && mCar.style.phoneDayColorMatrix != null && mCar.style.phoneDayColorMatrix.length == 20
                && mCar.style.carColorMatrix != null && mCar.style.carColorMatrix.length == 20
                && mCar.style.carDayColorMatrix != null && mCar.style.carDayColorMatrix.length == 20,
                "All 4 live_map 20-float ColorMatrix arrays must parse");
        check(Math.abs(mCar.style.carColorMatrix[12] - 1.1f) < 1e-5f
                && Math.abs(mCar.style.carDayColorMatrix[4] - 5f) < 1e-5f,
                "carColorMatrix / carDayColorMatrix values mismatch");
        check(mAuto.style.carColorMatrix == null, "Malformed <20 float carColorMatrix must parse as null");
        check("img/mask_night.png".equals(mCar.style.mapMask) && "img/mask_car_night.png".equals(mCar.style.mapMaskCar),
                "Night mapMask/mapMaskCar mismatch");
        check(mPhone.hasDayLook() && "".equals(mPhone.bitmapAsset) && "img/phone_fb_day_only.png".equals(mPhone.otherBitmapAsset()),
                "day.bitmapAsset must work even when base bitmapAsset is empty");

        // Switch to DAY look in place
        com.gen5w.launcher.model.BackgroundSpec nightBgSnap = pack.background;
        pack.background.type = "bitmap"; // simulate runtime user bg override
        pack.setDay(true);
        check(pack.isDay(), "pack.isDay() must be true after setDay(true)");
        check(!nightBgSnap.visualsEqual(pack.background), "Day background must differ from night background");
        check("bitmap".equals(pack.background.type), "setDay(true) must preserve runtime background.type");
        check(pack.background.primaryColor == 0xFFEFF6FF && pack.background.secondaryColor == 0xFFDBEAFE
                && pack.background.accentColor == 0xFF0284C7 && pack.background.secondaryAccentColor == 0xFF38BDF8
                && pack.background.dimColor == 0x18FFFFFF
                && "img/bg_day.jpg".equals(pack.background.bitmapAsset)
                && "anim/day".equals(pack.background.framesDir)
                && "anim/day.gif".equals(pack.background.gifAsset)
                && "media/day.mp4".equals(pack.background.videoAsset),
                "background.day full override mismatch");
        check(pack.root.style.bgColor == 0xEEF8FAFC && "img/card_day.png".equals(pack.root.style.bgBitmapAsset)
                && "".equals(pack.root.style.bgAnimAsset) && pack.root.style.bgDimAlpha == 20 && pack.root.hasDayBgMedia(),
                "Root day style media/dim override mismatch");
        check("img/map_fb_day.png".equals(mCar.bitmapAsset) && "icons/sun.svg".equals(mCar.icon)
                && mCar.style.bgColor == 0xFFFFFFFF && mCar.style.textColor == 0xFF0F172A
                && "img/mask_day.png".equals(mCar.style.mapMask) && "img/mask_car_day.png".equals(mCar.style.mapMaskCar),
                "mCar day overrides mismatch");
        check("img/phone_fb_day_only.png".equals(mPhone.bitmapAsset) && "".equals(mPhone.otherBitmapAsset()),
                "mPhone day-only bitmapAsset swap mismatch");

        // Switch back to NIGHT look in place
        pack.setDay(false);
        check(!pack.isDay(), "pack.isDay() must be false after setDay(false)");
        check("img/bg_night.jpg".equals(pack.background.bitmapAsset) && pack.background.primaryColor == 0xFF070C14,
                "Background failed to restore night values");
        check("anim/card_night".equals(pack.root.style.bgAnimAsset) && pack.root.style.bgDimAlpha == 90,
                "Root panel failed to restore night bgAnimAsset");
        check("img/map_fb_night.png".equals(mCar.bitmapAsset) && "icons/moon.svg".equals(mCar.icon)
                && "img/mask_night.png".equals(mCar.style.mapMask) && "img/mask_car_night.png".equals(mCar.style.mapMaskCar),
                "mCar failed to restore night values");
        check("".equals(mPhone.bitmapAsset) && "img/phone_fb_day_only.png".equals(mPhone.otherBitmapAsset()),
                "mPhone failed to restore empty night bitmapAsset");
        System.out.println("ok  ThemePack live_map (mapSource, 4 ColorMatrices, masks) & full day/background.day schema verified");
    }

    private static void testCarLightTunnelDebounce() {
        check(CarLightDebouncer.AUTO_DEBOUNCE_MS == 4000L, "AUTO_DEBOUNCE_MS must be 4000ms");

        // 1. Seeded from prefs (night), first live reading (day) applies immediately (0ms)
        CarLightDebouncer deb = new CarLightDebouncer(false, false);
        CarLightDebouncer.Decision d0 = deb.evaluate(true, false, 100L);
        check(d0.applyNow && d0.newDay && d0.scheduleDelayMs == 0L && deb.isCurrentDay() && deb.isInitialized(),
                "Initial boot reading must apply immediately");

        // 2. Short tunnel drive-through (< 4000ms): must NOT flicker to night!
        CarLightDebouncer.Decision enterTunnel = deb.evaluate(false, false, 10_000L);
        check(!enterTunnel.applyNow && enterTunnel.scheduleDelayMs == 4000L && deb.isCurrentDay() && deb.hasPendingChange(),
                "Entering tunnel must schedule 4000ms debounce without flipping");

        // Repeated sensor callback mid-tunnel must NOT reset the original 4000ms deadline
        CarLightDebouncer.Decision midTunnel = deb.evaluate(false, false, 12_000L);
        check(!midTunnel.applyNow && midTunnel.scheduleDelayMs == 2000L && deb.isCurrentDay(),
                "Mid-tunnel repeat must keep remaining 2000ms delay");

        // Exiting tunnel at 3.5s reverts sensor to day -> cancels pending flip
        CarLightDebouncer.Decision exitTunnel = deb.evaluate(true, false, 13_500L);
        check(!exitTunnel.applyNow && exitTunnel.cancelPending && !deb.hasPendingChange() && deb.isCurrentDay(),
                "Exiting tunnel before 4s must cancel pending night flip");

        // 3. Sustained dusk/night (>= 4000ms): commits cleanly at 4000ms
        CarLightDebouncer.Decision duskStart = deb.evaluate(false, false, 20_000L);
        check(!duskStart.applyNow && duskStart.scheduleDelayMs == 4000L, "Dusk start must schedule 4000ms");
        CarLightDebouncer.Decision earlyTimer = deb.onTimerFired(23_999L);
        check(!earlyTimer.applyNow && earlyTimer.scheduleDelayMs == 1L && deb.isCurrentDay(),
                "Timer firing 1ms early must reschedule rather than flip prematurely");
        CarLightDebouncer.Decision duskCommit = deb.evaluate(false, false, 24_000L);
        check(duskCommit.applyNow && !duskCommit.newDay && !deb.isCurrentDay() && !deb.hasPendingChange(),
                "Sustained 4000ms night reading must commit");

        // 4. Manual OEM MODE_DAY/MODE_NIGHT or user override applies immediately (0ms) and cancels pending auto flip
        CarLightDebouncer.Decision pendingAuto = deb.evaluate(true, false, 30_000L);
        check(!pendingAuto.applyNow && deb.hasPendingChange(), "Auto flip to day should be pending");
        CarLightDebouncer.Decision manualDay = deb.evaluate(true, true, 30_500L);
        check(manualDay.applyNow && manualDay.newDay && manualDay.cancelPending && manualDay.scheduleDelayMs == 0L
                && deb.isCurrentDay() && !deb.hasPendingChange(),
                "Manual OEM MODE_DAY must apply immediately and cancel pending auto timer");
        CarLightDebouncer.Decision overrideNight = deb.evaluate(false, true, 31_000L);
        check(overrideNight.applyNow && !overrideNight.newDay && overrideNight.scheduleDelayMs == 0L && !deb.isCurrentDay(),
                "User settings override to night must apply immediately");

        // 5. onTimerFired commit path (when sensor read fails at timer expiry)
        deb.evaluate(true, false, 40_000L);
        CarLightDebouncer.Decision timerCommit = deb.onTimerFired(44_000L);
        check(timerCommit.applyNow && timerCommit.newDay && deb.isCurrentDay(),
                "onTimerFired at 4000ms must commit pending change");
        System.out.println("ok  CarLightDebouncer 4000ms tunnel debounce, immediate boot/manual/override & cancel paths verified");
    }

    private static void testClimateIntakeRecircSpec() {
        // OEM-verified DATCFlag.INTAKE (11 / 0x0b):
        //   INTAKE_REC_OFF (Fresh Air) = 0, INTAKE_REC_ON (Recirculate) = 1, VR set2 = -1 (INVALID_VALUE).
        //   Sending 2 (BaseDisp.NO_USED) is ignored by the DATC ECU!
        check(ClimateIntakeSpec.DATC_FLAG_INTAKE == 11
                && ClimateIntakeSpec.INTAKE_FRESH_AIR == 0
                && ClimateIntakeSpec.INTAKE_RECIRC_ON == 1
                && ClimateIntakeSpec.VR_SET2_UNUSED == -1,
                "ClimateIntakeSpec constants must match OEM DATCFlag.INTAKE=11, OFF=0, ON=1, set2=-1");

        check(ClimateIntakeSpec.isCommand("climate_recirc_toggle")
                && ClimateIntakeSpec.isCommand("climate_recirc_on")
                && ClimateIntakeSpec.isCommand("climate_recirc_off")
                && ClimateIntakeSpec.isCommand("climate_fresh_air")
                && ClimateIntakeSpec.isCommand(" CLIMATE_FRESH_AIR ")
                && !ClimateIntakeSpec.isCommand("climate_sync_toggle")
                && !ClimateIntakeSpec.isCommand(null),
                "ClimateIntakeSpec.isCommand classification mismatch");

        // 1. Live DATC_IntakeDisp normalization: 0 -> "0" (Fresh Air), 1 -> "1" (Recirc ON), 2/3/<0/NaN/null -> null
        check("0".equals(ClimateIntakeSpec.normalizeStatusToBinary(Float.valueOf(0.0f))),
                "DATC_IntakeDisp=0 must normalize to \"0\" (Fresh Air)");
        check("1".equals(ClimateIntakeSpec.normalizeStatusToBinary(Float.valueOf(1.0f))),
                "DATC_IntakeDisp=1 must normalize to \"1\" (Recirc ON)");
        check(ClimateIntakeSpec.normalizeStatusToBinary(Float.valueOf(2.0f)) == null
                && ClimateIntakeSpec.normalizeStatusToBinary(Float.valueOf(3.0f)) == null
                && ClimateIntakeSpec.normalizeStatusToBinary(Float.valueOf(-1.0f)) == null
                && ClimateIntakeSpec.normalizeStatusToBinary(Float.valueOf(Float.NaN)) == null
                && ClimateIntakeSpec.normalizeStatusToBinary(Float.valueOf(Float.POSITIVE_INFINITY)) == null
                && ClimateIntakeSpec.normalizeStatusToBinary(null) == null,
                "NO_USED(2), INVALID(3), negative, NaN, and null DATC_IntakeDisp must normalize to null");

        // 2. Explicit Recirc ON sends 1 regardless of current state
        ClimateIntakeSpec.Resolution onFromOff = ClimateIntakeSpec.resolve("climate_recirc_on", Float.valueOf(0.0f), "0");
        ClimateIntakeSpec.Resolution onFromOn = ClimateIntakeSpec.resolve("climate_recirc_on", Float.valueOf(1.0f), "1");
        check(onFromOff != null && onFromOff.wantRecirc && onFromOff.datcFlag == 11
                && onFromOff.payloadVal == 1 && onFromOff.vrSet2 == -1 && "1".equals(onFromOff.binaryState),
                "climate_recirc_on (from OFF) must send flag=11, val=1, set2=-1");
        check(onFromOn != null && onFromOn.wantRecirc && onFromOn.datcFlag == 11
                && onFromOn.payloadVal == 1 && onFromOn.vrSet2 == -1 && "1".equals(onFromOn.binaryState),
                "climate_recirc_on (from ON) must send flag=11, val=1, set2=-1");

        // 3. Explicit Fresh Air / Recirc OFF sends 0 (INTAKE_REC_OFF, NEVER 2!) regardless of current state
        ClimateIntakeSpec.Resolution freshFromOn = ClimateIntakeSpec.resolve("climate_fresh_air", Float.valueOf(1.0f), "1");
        ClimateIntakeSpec.Resolution freshFromOff = ClimateIntakeSpec.resolve("climate_fresh_air", Float.valueOf(0.0f), "0");
        ClimateIntakeSpec.Resolution offAlias = ClimateIntakeSpec.resolve("climate_recirc_off", Float.valueOf(1.0f), "1");
        check(freshFromOn != null && !freshFromOn.wantRecirc && freshFromOn.datcFlag == 11
                && freshFromOn.payloadVal == 0 && freshFromOn.vrSet2 == -1 && "0".equals(freshFromOn.binaryState),
                "climate_fresh_air (from ON) must send flag=11, val=0 (INTAKE_REC_OFF), set2=-1");
        check(freshFromOff != null && !freshFromOff.wantRecirc && freshFromOff.payloadVal == 0 && freshFromOff.vrSet2 == -1,
                "climate_fresh_air (from OFF) must send flag=11, val=0, set2=-1");
        check(offAlias != null && !offAlias.wantRecirc && offAlias.datcFlag == 11
                && offAlias.payloadVal == 0 && offAlias.vrSet2 == -1 && "0".equals(offAlias.binaryState),
                "climate_recirc_off must alias Fresh Air and send flag=11, val=0, set2=-1");

        // 4. Recirculate Toggle works BOTH ways (OFF -> ON sends 1; ON -> OFF sends 0)
        ClimateIntakeSpec.Resolution togOffToOn = ClimateIntakeSpec.resolve("climate_recirc_toggle", Float.valueOf(0.0f), "0");
        ClimateIntakeSpec.Resolution togOnToOff = ClimateIntakeSpec.resolve("climate_recirc_toggle", Float.valueOf(1.0f), "1");
        check(togOffToOn != null && togOffToOn.wantRecirc && togOffToOn.payloadVal == 1 && togOffToOn.vrSet2 == -1,
                "climate_recirc_toggle from OFF must send 1 (Recirc ON)");
        check(togOnToOff != null && !togOnToOff.wantRecirc && togOnToOff.payloadVal == 0 && togOnToOff.vrSet2 == -1,
                "climate_recirc_toggle from ON must send 0 (Fresh Air / Recirc OFF)");

        // 5. Live DATC_IntakeDisp overrides stale snapshot; sentinel live status falls back to snapshot
        ClimateIntakeSpec.Resolution liveOnStaleOff = ClimateIntakeSpec.resolve("climate_recirc_toggle", Float.valueOf(1.0f), "0");
        ClimateIntakeSpec.Resolution liveOffStaleOn = ClimateIntakeSpec.resolve("climate_recirc_toggle", Float.valueOf(0.0f), "1");
        ClimateIntakeSpec.Resolution sentinelLiveSnapOn = ClimateIntakeSpec.resolve("climate_recirc_toggle", Float.valueOf(2.0f), "1");
        ClimateIntakeSpec.Resolution nullLiveSnapOff = ClimateIntakeSpec.resolve("climate_recirc_toggle", null, "0");
        check(liveOnStaleOff != null && !liveOnStaleOff.wantRecirc && liveOnStaleOff.payloadVal == 0,
                "Live DATC=1 must override stale snap=\"0\" so toggle turns Recirc OFF (0)");
        check(liveOffStaleOn != null && liveOffStaleOn.wantRecirc && liveOffStaleOn.payloadVal == 1,
                "Live DATC=0 must override stale snap=\"1\" so toggle turns Recirc ON (1)");
        check(sentinelLiveSnapOn != null && !sentinelLiveSnapOn.wantRecirc && sentinelLiveSnapOn.payloadVal == 0,
                "NO_USED(2) live status must fall back to snap=\"1\" so toggle turns Recirc OFF (0)");
        check(nullLiveSnapOff != null && nullLiveSnapOff.wantRecirc && nullLiveSnapOff.payloadVal == 1,
                "Null live status must fall back to snap=\"0\" so toggle turns Recirc ON (1)");

        check(ClimateIntakeSpec.resolve("climate_ac_toggle", Float.valueOf(1.0f), "1") == null,
                "Non-intake command must resolve to null");
        System.out.println("ok  ClimateIntakeSpec verified against OEM DATCService/VRClimate (flag 11: 0=Fresh Air, 1=Recirc ON, set2=-1, toggle both ways)");
    }

    private static void testWindowCommandPolarity() {
        // OEM-verified Gen5W ground truth (automotive.odex BCMConstants$WindowCmdType +
        // HKMC_EngineerMode VRSunroof C_*WindowCmdAVN5/6 + HKMC_VoiceHandler FeatureVehicle.U()/gu()):
        //   window_all_open  (All DOWN): set_Window_ALL_UPDOWN(4), BCM fallback (5,5,7,5,5)
        //   window_all_close (All UP)  : set_Window_ALL_UPDOWN(1), BCM fallback (6,6,7,6,6)
        //   window_all_half  (All 50%) : set_Window_ALL_UPDOWN(0), BCM fallback (4,4,7,4,4)
        //   window_all_vent  (Vent 25%): set_Window_ALL_UPDOWN(2) + RL/RR(3), BCM fallback (3,3,7,3,3)
        WindowCommandSpec allOpen = WindowCommandSpec.resolve("window_all_open");
        check(allOpen != null && "set_Window_ALL_UPDOWN".equals(allOpen.vrMethod)
                && allOpen.secondaryVrMethod == null
                && allOpen.vrVal == 4 && allOpen.bcmDrv == 5 && allOpen.bcmAst == 5
                && allOpen.bcmIms == 7 && allOpen.bcmRl == 5 && allOpen.bcmRr == 5
                && !allOpen.needsRearVentFollowup,
                "window_all_open must map to VR=4, BCM=(5,5,7,5,5)");
        WindowCommandSpec allDownAlias = WindowCommandSpec.resolve("window_all_down");
        check(allDownAlias != null && allDownAlias.vrVal == 4 && allDownAlias.bcmDrv == 5,
                "window_all_down must alias window_all_open");

        WindowCommandSpec allClose = WindowCommandSpec.resolve("window_all_close");
        check(allClose != null && "set_Window_ALL_UPDOWN".equals(allClose.vrMethod)
                && allClose.secondaryVrMethod == null
                && allClose.vrVal == 1 && allClose.bcmDrv == 6 && allClose.bcmAst == 6
                && allClose.bcmIms == 7 && allClose.bcmRl == 6 && allClose.bcmRr == 6
                && !allClose.needsRearVentFollowup,
                "window_all_close must map to VR=1, BCM=(6,6,7,6,6)");
        WindowCommandSpec allUpAlias = WindowCommandSpec.resolve("window_all_up");
        check(allUpAlias != null && allUpAlias.vrVal == 1 && allUpAlias.bcmDrv == 6,
                "window_all_up must alias window_all_close");

        WindowCommandSpec allHalf = WindowCommandSpec.resolve("window_all_half");
        check(allHalf != null && "set_Window_ALL_UPDOWN".equals(allHalf.vrMethod)
                && allHalf.secondaryVrMethod == null
                && allHalf.vrVal == 0 && allHalf.bcmDrv == 4 && allHalf.bcmAst == 4
                && allHalf.bcmIms == 7 && allHalf.bcmRl == 4 && allHalf.bcmRr == 4
                && !allHalf.needsRearVentFollowup,
                "window_all_half must map to VR=0, BCM=(4,4,7,4,4)");

        WindowCommandSpec allVent = WindowCommandSpec.resolve("window_all_vent");
        check(allVent != null && "set_Window_ALL_UPDOWN".equals(allVent.vrMethod)
                && allVent.secondaryVrMethod == null
                && allVent.vrVal == 2 && allVent.bcmDrv == 3 && allVent.bcmAst == 3
                && allVent.bcmIms == 7 && allVent.bcmRl == 3 && allVent.bcmRr == 3
                && allVent.needsRearVentFollowup,
                "window_all_vent must map to VR=2 + rear vent followup, BCM=(3,3,7,3,3)");

        // Individual window polarity (BCMConstants$WindowCmdType):
        //   1 = MANUAL_DOWN (Inch DOWN), 2 = MANUAL_UP (Inch UP), 3 = OPEN_25P (Vent),
        //   4 = OPEN_50P (50%), 5 = AUTO_DOWN (Full DOWN / open), 6 = AUTO_UP (Full UP / close).
        // Must match BCM_ALL_* polarity with zero conflict!
        check(WindowCommandSpec.SINGLE_OPEN_DOWN == WindowCommandSpec.BCM_ALL_OPEN_DOWN
                && WindowCommandSpec.SINGLE_CLOSE_UP == WindowCommandSpec.BCM_ALL_CLOSE_UP
                && WindowCommandSpec.SINGLE_HALF == WindowCommandSpec.BCM_ALL_HALF
                && WindowCommandSpec.SINGLE_VENT == WindowCommandSpec.BCM_ALL_VENT,
                "Single and All BCM window polarity constants must never conflict");

        String[][] positions = {
                { "fl", "set_DrvWDW_Cmd_AVN" },
                { "fr", "set_AstWDW_Cmd_AVN" },
                { "rl", "set_RLWDW_Cmd_AVN" },
                { "rr", "set_RRWDW_Cmd_AVN" }
        };
        for (int i = 0; i < positions.length; i++) {
            String pos = positions[i][0];
            String vrMethod = positions[i][1];
            WindowCommandSpec open = WindowCommandSpec.resolve("window_" + pos + "_open");
            WindowCommandSpec down = WindowCommandSpec.resolve("window_" + pos + "_down");
            WindowCommandSpec close = WindowCommandSpec.resolve("window_" + pos + "_close");
            WindowCommandSpec up = WindowCommandSpec.resolve("window_" + pos + "_up");
            WindowCommandSpec half = WindowCommandSpec.resolve("window_" + pos + "_half");
            WindowCommandSpec vent = WindowCommandSpec.resolve("window_" + pos + "_vent");
            WindowCommandSpec inchDown = WindowCommandSpec.resolve("window_" + pos + "_inch_down");
            WindowCommandSpec inchUp = WindowCommandSpec.resolve("window_" + pos + "_inch_up");
            checkSingleWindow(open, vrMethod, 5, i);
            checkSingleWindow(down, vrMethod, 5, i);
            checkSingleWindow(close, vrMethod, 6, i);
            checkSingleWindow(up, vrMethod, 6, i);
            checkSingleWindow(half, vrMethod, 4, i);
            checkSingleWindow(vent, vrMethod, 3, i);
            checkSingleWindow(inchDown, vrMethod, 1, i);
            checkSingleWindow(inchUp, vrMethod, 2, i);
        }

        // Pair window commands (left/right/front/rear) must share the exact same OEM polarity (5=DOWN, 6=UP)
        checkPairWindow(WindowCommandSpec.resolve("window_left_open"), "set_DrvWDW_Cmd_AVN", "set_RLWDW_Cmd_AVN", 5, 0, 2);
        checkPairWindow(WindowCommandSpec.resolve("window_left_down"), "set_DrvWDW_Cmd_AVN", "set_RLWDW_Cmd_AVN", 5, 0, 2);
        checkPairWindow(WindowCommandSpec.resolve("window_left_close"), "set_DrvWDW_Cmd_AVN", "set_RLWDW_Cmd_AVN", 6, 0, 2);
        checkPairWindow(WindowCommandSpec.resolve("window_left_up"), "set_DrvWDW_Cmd_AVN", "set_RLWDW_Cmd_AVN", 6, 0, 2);
        checkPairWindow(WindowCommandSpec.resolve("window_right_open"), "set_AstWDW_Cmd_AVN", "set_RRWDW_Cmd_AVN", 5, 1, 3);
        checkPairWindow(WindowCommandSpec.resolve("window_right_close"), "set_AstWDW_Cmd_AVN", "set_RRWDW_Cmd_AVN", 6, 1, 3);
        checkPairWindow(WindowCommandSpec.resolve("window_front_open"), "set_DrvWDW_Cmd_AVN", "set_AstWDW_Cmd_AVN", 5, 0, 1);
        checkPairWindow(WindowCommandSpec.resolve("window_front_close"), "set_DrvWDW_Cmd_AVN", "set_AstWDW_Cmd_AVN", 6, 0, 1);
        checkPairWindow(WindowCommandSpec.resolve("window_rear_open"), "set_RLWDW_Cmd_AVN", "set_RRWDW_Cmd_AVN", 5, 2, 3);
        checkPairWindow(WindowCommandSpec.resolve("window_rear_close"), "set_RLWDW_Cmd_AVN", "set_RRWDW_Cmd_AVN", 6, 2, 3);

        check(WindowCommandSpec.resolve("door_lock") == null && WindowCommandSpec.resolve("window_unknown") == null,
                "Non-window commands must resolve to null");
        System.out.println("ok  Window command polarity verified against OEM BCMConstants/EngineerMode/VoiceHandler (all + FL/FR/RL/RR + left/right/front/rear)");
    }

    private static void testUtilityModeSpec() {
        // 1. Hardware-verified VCU_UTILMODUSMSTA (0x50) normalization: 2 -> "1" (ON), 1 -> "0" (OFF), others -> null
        check("1".equals(UtilityModeSpec.normalizeStatusToBinary(Integer.valueOf(2))),
                "VCU_UTILMODUSMSTA=2 must normalize to \"1\"");
        check("0".equals(UtilityModeSpec.normalizeStatusToBinary(Integer.valueOf(1))),
                "VCU_UTILMODUSMSTA=1 must normalize to \"0\"");
        check(UtilityModeSpec.normalizeStatusToBinary(Integer.valueOf(0)) == null
                && UtilityModeSpec.normalizeStatusToBinary(Integer.valueOf(3)) == null
                && UtilityModeSpec.normalizeStatusToBinary(Integer.valueOf(0xFF)) == null
                && UtilityModeSpec.normalizeStatusToBinary(Integer.valueOf(0xFFFF)) == null
                && UtilityModeSpec.normalizeStatusToBinary(Integer.valueOf(-1)) == null
                && UtilityModeSpec.normalizeStatusToBinary(null) == null,
                "Invalid/uninitialized VCU_UTILMODUSMSTA values must normalize to null");

        // 2. Command matching, toggle resolution, & setUtilModeSet(int) polarity (2=ON, 1=OFF)
        check(UtilityModeSpec.isCommand("utility_mode_toggle")
                && UtilityModeSpec.isCommand("utility_mode_on")
                && UtilityModeSpec.isCommand("utility_mode_off")
                && UtilityModeSpec.isCommand(" UTILITY_MODE_ON ")
                && !UtilityModeSpec.isCommand("precondition_toggle")
                && !UtilityModeSpec.isCommand(null),
                "UtilityModeSpec.isCommand classification mismatch");
        check(UtilityModeSpec.resolveWantOn("utility_mode_on", false)
                && UtilityModeSpec.resolveWantOn("utility_mode_on", true)
                && !UtilityModeSpec.resolveWantOn("utility_mode_off", false)
                && !UtilityModeSpec.resolveWantOn("utility_mode_off", true)
                && UtilityModeSpec.resolveWantOn("utility_mode_toggle", false)
                && !UtilityModeSpec.resolveWantOn("utility_mode_toggle", true),
                "UtilityModeSpec.resolveWantOn resolution mismatch");
        check(UtilityModeSpec.requestModeCode(true) == 2 && UtilityModeSpec.requestModeCode(false) == 1,
                "IHEVService.setUtilModeSet polarity must be 2=ON, 1=OFF (matching Gen5WDigitalControlApp)");

        // 3. Fail-closed PARK + EV READY preconditions when engaging Utility Mode
        check(UtilityModeSpec.checkEngagePreconditions(null, Integer.valueOf(1)) != null,
                "Unknown gear.park must fail closed when engaging Utility Mode");
        check(UtilityModeSpec.checkEngagePreconditions(Boolean.FALSE, Integer.valueOf(1)) != null,
                "Not in PARK must refuse engaging Utility Mode");
        check(UtilityModeSpec.checkEngagePreconditions(Boolean.TRUE, Integer.valueOf(0)) != null,
                "In PARK but EV READY=0 must refuse engaging Utility Mode");
        check(UtilityModeSpec.checkEngagePreconditions(Boolean.TRUE, Integer.valueOf(1)) == null,
                "In PARK and EV READY=1 must allow engaging Utility Mode");
        check(UtilityModeSpec.checkEngagePreconditions(Boolean.TRUE, null) == null,
                "In PARK with unreadable EV READY should defer final check to VCU");

        // 4. VCU feedback interpretation matching Gen5WDigitalControlApp
        UtilityModeSpec.FeedbackResult engaged = UtilityModeSpec.interpretFeedback(
                true, Integer.valueOf(2), Integer.valueOf(0), Integer.valueOf(1));
        check(engaged.ok && engaged.message.contains("ENGAGED"), "Expected ENGAGED feedback");

        UtilityModeSpec.FeedbackResult refused = UtilityModeSpec.interpretFeedback(
                true, Integer.valueOf(1), Integer.valueOf(2), Integer.valueOf(0));
        check(!refused.ok && refused.message.contains("Conditions Not Met"), "Expected Conditions Not Met refusal");

        UtilityModeSpec.FeedbackResult stayedOff = UtilityModeSpec.interpretFeedback(
                true, Integer.valueOf(1), Integer.valueOf(0), Integer.valueOf(1));
        check(!stayedOff.ok && stayedOff.message.contains("Stayed OFF"), "Expected Stayed OFF feedback");

        UtilityModeSpec.FeedbackResult offDone = UtilityModeSpec.interpretFeedback(
                false, Integer.valueOf(1), Integer.valueOf(0), Integer.valueOf(1));
        check(offDone.ok && offDone.message.contains("OFF"), "Expected Off Sent (OFF) feedback");

        UtilityModeSpec.FeedbackResult offStillOn = UtilityModeSpec.interpretFeedback(
                false, Integer.valueOf(2), Integer.valueOf(0), Integer.valueOf(1));
        check(offStillOn.ok && offStillOn.message.contains("Start button"), "Expected press Start button hint when still ON");

        System.out.println("ok  UtilityModeSpec verified against Gen5WDigitalControlApp (0x50/0x51, polarity 2/1, PARK+READY guards & feedback)");
    }

    private static void checkSingleWindow(WindowCommandSpec s, String expectedMethod, int expectedCode, int slot) {
        check(s != null && expectedMethod.equals(s.vrMethod) && s.secondaryVrMethod == null
                && s.vrVal == expectedCode
                && !s.needsRearVentFollowup && s.bcmIms == 7
                && s.bcmDrv == (slot == 0 ? expectedCode : 0)
                && s.bcmAst == (slot == 1 ? expectedCode : 0)
                && s.bcmRl == (slot == 2 ? expectedCode : 0)
                && s.bcmRr == (slot == 3 ? expectedCode : 0),
                "Single window spec mismatch for " + expectedMethod + " code=" + expectedCode);
    }

    private static void checkPairWindow(
            WindowCommandSpec s,
            String expectedMethodA,
            String expectedMethodB,
            int expectedCode,
            int slotA,
            int slotB) {
        check(s != null && expectedMethodA.equals(s.vrMethod) && expectedMethodB.equals(s.secondaryVrMethod)
                && s.vrVal == expectedCode
                && !s.needsRearVentFollowup && s.bcmIms == 7
                && s.bcmDrv == ((slotA == 0 || slotB == 0) ? expectedCode : 0)
                && s.bcmAst == ((slotA == 1 || slotB == 1) ? expectedCode : 0)
                && s.bcmRl == ((slotA == 2 || slotB == 2) ? expectedCode : 0)
                && s.bcmRr == ((slotA == 3 || slotB == 3) ? expectedCode : 0),
                "Pair window spec mismatch for " + expectedMethodA + "+" + expectedMethodB + " code=" + expectedCode);
    }

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("TEST FAILED: " + msg);
        }
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) deleteTree(k);
        }
        f.delete();
    }
}
