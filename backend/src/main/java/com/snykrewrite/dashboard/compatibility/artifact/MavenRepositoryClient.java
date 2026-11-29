package com.snykrewrite.dashboard.compatibility.artifact;

import com.snykrewrite.dashboard.config.DashboardProperties;
import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Resolves artifacts in this order: the developer's local Maven repository (already downloaded by builds),
 * this application's own cache, then the remote repository (Maven Central by default). Downloads are written to a
 * temp file and atomically moved, so concurrent analyses never observe half-written jars.
 */
@Component
class MavenRepositoryClient implements ArtifactRepository {

    private static final Logger log = LoggerFactory.getLogger(MavenRepositoryClient.class);
    private static final Pattern SAFE_SEGMENT = Pattern.compile("[A-Za-z0-9_.+\\-]+");

    private final HttpClient http;
    private final DashboardProperties.Compatibility config;

    MavenRepositoryClient(HttpClient http, DashboardProperties properties) {
        this.http = http;
        this.config = properties.compatibility();
    }

    @Override
    public Path jar(PackageCoordinate pkg, String version) {
        return resolve(pkg, version, "jar")
                .orElseThrow(() -> new ArtifactUnavailableException("%s:%s was not found locally or in %s"
                        .formatted(pkg.displayName(), version, config.remoteRepositoryUrl())));
    }

    @Override
    public Optional<Path> pom(PackageCoordinate pkg, String version) {
        return resolve(pkg, version, "pom");
    }

    @Override
    public List<String> versions(PackageCoordinate pkg) {
        requireMaven(pkg);
        URI uri = URI.create(base() + groupPath(pkg) + "/" + pkg.name() + "/maven-metadata.xml");
        try {
            HttpResponse<InputStream> response = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30)).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() != 200) {
                return List.of();
            }
            try (InputStream body = response.body()) {
                Document doc = SecureXml.parse(body);
                NodeList nodes = doc.getElementsByTagName("version");
                List<String> versions = new ArrayList<>();
                for (int i = 0; i < nodes.getLength(); i++) {
                    versions.add(nodes.item(i).getTextContent().trim());
                }
                versions.sort(Comparator.comparing(ArtifactVersion::of));
                return versions;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (Exception e) {
            log.warn("Could not list versions of {}: {}", pkg, e.getMessage());
            return List.of();
        }
    }

    private Optional<Path> resolve(PackageCoordinate pkg, String version, String extension) {
        requireMaven(pkg);
        if (!SAFE_SEGMENT.matcher(version).matches()) {
            throw new IllegalArgumentException("Illegal version: " + version);
        }
        String relative = groupPath(pkg) + "/" + pkg.name() + "/" + version + "/" + pkg.name() + "-" + version + "." + extension;
        Path local = config.localMavenRepository().resolve(relative);
        if (Files.isRegularFile(local)) {
            return Optional.of(local);
        }
        Path cached = config.artifactCacheDir().resolve(relative);
        if (Files.isRegularFile(cached)) {
            return Optional.of(cached);
        }
        return download(URI.create(base() + relative), cached);
    }

    private Optional<Path> download(URI uri, Path target) {
        try {
            Files.createDirectories(target.getParent());
            Path temp = Files.createTempFile(target.getParent(), "dl-", ".part");
            HttpResponse<Path> response = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(2)).GET().build(),
                    HttpResponse.BodyHandlers.ofFile(temp));
            if (response.statusCode() != 200) {
                Files.deleteIfExists(temp);
                return Optional.empty();
            }
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            log.info("Downloaded {}", uri);
            return Optional.of(target);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (IOException e) {
            throw new ArtifactUnavailableException("Download failed: " + uri, e);
        }
    }

    private String base() {
        String url = config.remoteRepositoryUrl().toString();
        return url.endsWith("/") ? url : url + "/";
    }

    private static String groupPath(PackageCoordinate pkg) {
        for (String segment : pkg.namespace().split("\\.")) {
            if (!SAFE_SEGMENT.matcher(segment).matches()) {
                throw new IllegalArgumentException("Illegal groupId: " + pkg.namespace());
            }
        }
        if (!SAFE_SEGMENT.matcher(pkg.name()).matches()) {
            throw new IllegalArgumentException("Illegal artifactId: " + pkg.name());
        }
        return pkg.namespace().replace('.', '/');
    }

    private static void requireMaven(PackageCoordinate pkg) {
        if (!pkg.isMaven()) {
            throw new ArtifactUnavailableException("Only Maven artifacts can be resolved, not " + pkg.ecosystem());
        }
    }
}
