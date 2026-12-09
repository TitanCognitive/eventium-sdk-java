package ai.eventium.sdk;

/**
 * The package version.
 *
 * <p>Kept in one place and asserted against {@code pom.xml} by
 * {@code PackageMetadataTest}, so a published jar whose manifest and
 * {@code VERSION} disagree is not possible.
 */
public final class Version {

    /** The released version of this SDK. */
    public static final String VERSION = "0.1.0";

    private Version() {
    }
}
