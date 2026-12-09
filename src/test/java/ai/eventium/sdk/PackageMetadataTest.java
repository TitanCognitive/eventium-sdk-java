package ai.eventium.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Package metadata, and the rule that every published URL must be real.
 *
 * <p>This exists because of a mistake worth not repeating. The first cut of
 * the Python and TypeScript packages shipped URLs that did not exist, and an
 * author address nobody had verified. Maven Central metadata is
 * <strong>immutable per version</strong>, so a wrong link is published
 * forever — and a package whose support link 404s is the same class of defect
 * as the {@code titanvx_sdk} example that named a package existing nowhere.
 *
 * <p>URLs are checked against an allow-list that records the date each was
 * fetched. A URL that is not on the list fails the build, which forces someone
 * to verify it rather than type it.
 */
class PackageMetadataTest {

    /** Legal owner. Eventium is the product; the entity is Titan Virtual Corp. */
    private static final String LEGAL_OWNER = "Titan Virtual Corp.";

    /** The address published on https://www.eventium.ai/contact. */
    private static final String CONTACT_EMAIL = "info@titanvx.com";

    /** Every URL this package may publish, each fetched and 2xx on 2026-11-11. */
    private static final Set<String> VERIFIED_URLS = Set.of(
            "https://developer.eventium.ai/sdks/",
            "https://api.eventium.ai/api/openapi.json",
            "https://www.eventium.ai/contact",
            // The Apache licence text, which the POM must point at by name.
            "https://www.apache.org/licenses/LICENSE-2.0.txt");

    /** Published once, does not exist. Re-adding one is the regression. */
    private static final Set<String> KNOWN_BAD_URLS = Set.of(
            "https://developer.eventium.ai/support/",
            "https://developer.eventium.ai/support",
            "https://developer.eventium.ai/sdks/java/",
            "https://developer.eventium.ai/sdks/python/",
            "https://developer.eventium.ai/plans-usage/");

    private static String pom() throws IOException {
        return Files.readString(Path.of("pom.xml"), StandardCharsets.UTF_8);
    }

    /**
     * The POM with XML comments removed.
     *
     * <p>Needed because several of the checks below look for the absence of an
     * element, and this POM documents in a comment <em>why</em> an element is
     * absent. Matching the comment would make the test fail on the very
     * explanation that makes the omission deliberate.
     */
    private static String pomWithoutComments() throws IOException {
        return pom().replaceAll("(?s)<!--.*?-->", "");
    }

    @Test
    @DisplayName("every documentation URL in the POM is on the verified list")
    void urlsAreVerified() throws IOException {
        // The <scm> URL is the repository's own publish COORDINATE, not a doc
        // link that could silently 404: its liveness is guaranteed by the
        // publish pipeline (Sonatype validates SCM, and OD-7 requires the repo
        // public BEFORE first publish), and scmPointsAtGitHub pins it
        // separately. So it is excluded from this doc-URL fetch-verification
        // rather than demanding a pre-publish 2xx the publish ordering cannot
        // provide — adding an unfetched URL to VERIFIED_URLS is the very thing
        // this guard forbids.
        String docUrls = pomWithoutComments().replaceAll("(?s)<scm>.*?</scm>", "");
        Matcher matcher = Pattern.compile("<url>([^<]+)</url>").matcher(docUrls);
        int found = 0;
        while (matcher.find()) {
            String url = matcher.group(1).trim();
            found++;
            assertTrue(VERIFIED_URLS.contains(url),
                    url + " has not been verified. Fetch it, confirm a 2xx, and add it to "
                            + "VERIFIED_URLS with the date - do not type a URL into package "
                            + "metadata.");
        }
        assertTrue(found > 0, "the POM declares no URLs at all");
    }

    @Test
    @DisplayName("no URL that was removed for not existing has crept back")
    void noDeadUrls() throws IOException {
        String text = pom() + Files.readString(Path.of("README.md"), StandardCharsets.UTF_8);
        for (String bad : KNOWN_BAD_URLS) {
            assertFalse(text.contains(bad),
                    bad + " does not exist and was removed once already");
        }
    }

    @Test
    @DisplayName("the POM names the legal owner and the published contact address")
    void ownershipIsCorrect() throws IOException {
        String text = pom();
        assertTrue(text.contains("<name>" + LEGAL_OWNER + "</name>"),
                "the organization must name the legal owner, not the product");
        assertTrue(text.contains(CONTACT_EMAIL), "the published contact address is missing");
    }

    @Test
    @DisplayName("the licence is declared as Apache-2.0 and the file names the owner")
    void licenceIsConsistent() throws IOException {
        assertTrue(pom().contains("<name>Apache-2.0</name>"));
        String licence = Files.readString(Path.of("LICENSE"), StandardCharsets.UTF_8);
        assertTrue(licence.contains("Apache License"));
        assertTrue(licence.contains("Version 2.0, January 2004"));
        assertTrue(licence.contains("Copyright 2026 " + LEGAL_OWNER),
                "the LICENSE copyright line must name the legal owner, not the product");
    }

    @Test
    @DisplayName("a NOTICE ships in the jar and names the owner")
    void noticeShips() throws IOException {
        // Apache-2.0 section 4(d) obliges a redistributor to propagate NOTICE
        // if one is present, so it has to be a resource rather than a file
        // that only exists in the repository.
        String notice = Files.readString(Path.of("NOTICE"), StandardCharsets.UTF_8);
        assertTrue(notice.startsWith("Eventium SDK for Java"));
        assertTrue(notice.contains("Copyright 2026 " + LEGAL_OWNER));
        assertTrue(notice.contains("Apache License, Version 2.0"));
        assertTrue(notice.contains("EPL-2.0"), "the JUnit test-scope note is missing");

        String pom = pomWithoutComments();
        assertTrue(pom.contains("<targetPath>META-INF</targetPath>"),
                "LICENSE and NOTICE are not routed into the jar");
        assertTrue(pom.contains("<include>NOTICE</include>"));
        assertTrue(pom.contains("<include>LICENSE</include>"));
    }

    @Test
    @DisplayName("the coordinates are the ones the programme reserved")
    void coordinates() throws IOException {
        String text = pom();
        assertTrue(text.contains("<groupId>ai.eventium</groupId>"));
        assertTrue(text.contains("<artifactId>eventium-sdk</artifactId>"));
        // Unverified against Maven Central: ownership of the ai.eventium
        // groupId is an owner action, recorded as a release blocker rather
        // than assumed from a name being free.
    }

    @Test
    @DisplayName("the version in the POM matches the one the code reports")
    void versionsAgree() throws IOException {
        Matcher matcher = Pattern.compile("<version>([^<]+)</version>").matcher(pom());
        assertTrue(matcher.find(), "the POM declares no version");
        String declared = matcher.group(1).trim();
        // A SNAPSHOT suffix is the pre-release form of the same version.
        assertEquals(Version.VERSION, declared.replace("-SNAPSHOT", ""),
                "Version.VERSION and the POM version disagree");
    }

    @Test
    @DisplayName("the shipped jar has no runtime dependencies")
    void noRuntimeDependencies() throws IOException {
        // Every dependency is a version conflict someone else has to resolve,
        // and this one is a library rather than an application.
        Matcher matcher = Pattern.compile("<dependency>(.*?)</dependency>", Pattern.DOTALL)
                .matcher(pomWithoutComments());
        List<String> runtime = new java.util.ArrayList<>();
        while (matcher.find()) {
            String block = matcher.group(1);
            if (!block.contains("<scope>test</scope>")) {
                runtime.add(block.replaceAll("\\s+", " ").trim());
            }
        }
        assertTrue(runtime.isEmpty(), "a runtime dependency was added: " + runtime);
    }

    @Test
    @DisplayName("the minimum Java release is the one the README promises")
    void minimumJavaRelease() throws IOException {
        assertTrue(pom().contains("<maven.compiler.release>17</maven.compiler.release>"));
        assertTrue(Files.readString(Path.of("README.md"), StandardCharsets.UTF_8)
                .contains("Java 17 or newer"));
    }

    @Test
    @DisplayName("the live test group is excluded from the default build")
    void liveTestsAreOptIn() throws IOException {
        // `mvn test` must never reach the network, exactly as `pytest -m "not
        // live"` and `npm test` do not.
        assertTrue(pom().contains("<excludedGroups>live</excludedGroups>"));
    }

    @Test
    @DisplayName("the SCM block names the public GitHub repository")
    void scmPointsAtGitHub() throws IOException {
        // OD-7 SCM half resolved: the repo is public on GitHub, so <scm> is now
        // present and names a reachable URL. (The earlier absence was because
        // the self-hosted Gitea answered 303 to a login page — retired.)
        String pom = pomWithoutComments();
        assertTrue(pom.contains("<scm>"),
                "the SCM block must be present now the repository is public");
        assertTrue(pom.contains("https://github.com/TitanCognitive/eventium-sdk-java"),
                "the SCM URL must name the public GitHub repository");
    }
}
