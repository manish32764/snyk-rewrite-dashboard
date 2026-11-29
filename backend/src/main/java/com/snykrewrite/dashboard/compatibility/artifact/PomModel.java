package com.snykrewrite.dashboard.compatibility.artifact;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The parts of a POM that compatibility analysis needs, read with a hardened parser. Values are raw: property
 * interpolation and inheritance are the job of {@link EffectivePomResolver}.
 */
public record PomModel(
        String groupId,
        String artifactId,
        String version,
        Parent parent,
        Map<String, String> properties,
        List<Dependency> dependencies,
        List<Dependency> managedDependencies,
        List<String> modules) {

    public record Parent(String groupId, String artifactId, String version) {
    }

    public record Dependency(String groupId, String artifactId, String version, String scope, boolean optional,
                             String type) {

        public boolean isRuntimeRelevant() {
            return !optional && (scope == null || scope.equals("compile") || scope.equals("runtime"));
        }
    }

    public static PomModel read(Path pom) {
        try (InputStream in = Files.newInputStream(pom)) {
            return from(SecureXml.parse(in));
        } catch (IOException e) {
            throw new ArtifactUnavailableException("Cannot read " + pom, e);
        } catch (Exception e) {
            throw new ArtifactUnavailableException("Malformed POM " + pom + ": " + e.getMessage(), e);
        }
    }

    static PomModel from(Document doc) {
        Element project = doc.getDocumentElement();
        Parent parent = child(project, "parent")
                .map(p -> new Parent(text(p, "groupId"), text(p, "artifactId"), text(p, "version")))
                .orElse(null);
        Map<String, String> properties = new LinkedHashMap<>();
        child(project, "properties").ifPresent(props -> children(props).forEach(e -> properties.put(e.getTagName(),
                e.getTextContent().trim())));
        List<Dependency> deps = child(project, "dependencies").map(PomModel::dependencies).orElse(List.of());
        List<Dependency> managed = child(project, "dependencyManagement")
                .flatMap(dm -> child(dm, "dependencies")).map(PomModel::dependencies).orElse(List.of());
        List<String> modules = child(project, "modules")
                .map(m -> children(m).stream().map(e -> e.getTextContent().trim()).toList()).orElse(List.of());
        String groupId = Optional.ofNullable(text(project, "groupId")).orElse(parent == null ? null : parent.groupId());
        String version = Optional.ofNullable(text(project, "version")).orElse(parent == null ? null : parent.version());
        return new PomModel(groupId, text(project, "artifactId"), version, parent, properties, deps, managed, modules);
    }

    private static List<Dependency> dependencies(Element container) {
        List<Dependency> out = new ArrayList<>();
        for (Element d : children(container)) {
            if (d.getTagName().equals("dependency")) {
                out.add(new Dependency(text(d, "groupId"), text(d, "artifactId"), text(d, "version"),
                        text(d, "scope"), "true".equalsIgnoreCase(text(d, "optional")), text(d, "type")));
            }
        }
        return out;
    }

    private static Optional<Element> child(Element parent, String name) {
        return children(parent).stream().filter(e -> e.getTagName().equals(name)).findFirst();
    }

    private static List<Element> children(Element parent) {
        List<Element> out = new ArrayList<>();
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            if (nodes.item(i).getNodeType() == Node.ELEMENT_NODE) {
                out.add((Element) nodes.item(i));
            }
        }
        return out;
    }

    private static String text(Element parent, String name) {
        return child(parent, name).map(e -> e.getTextContent().trim()).filter(s -> !s.isEmpty()).orElse(null);
    }
}
