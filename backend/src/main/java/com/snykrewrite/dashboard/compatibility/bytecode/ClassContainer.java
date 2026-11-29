package com.snykrewrite.dashboard.compatibility.bytecode;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.OptionalInt;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * A jar or a classes directory. Lists binary class names and reads class-file versions directly from the
 * header bytes (u4 magic, u2 minor, u2 major) - cheaper and more reliable than parsing tool output for this.
 */
public final class ClassContainer {

    private static final int CLASS_MAGIC = 0xCAFEBABE;
    private static final int JAVA_1_RELEASE_OFFSET = 44; // major 52 == Java 8

    private final Path path;

    private ClassContainer(Path path) {
        this.path = path;
    }

    public static ClassContainer of(Path path) {
        if (!Files.exists(path)) {
            throw new IllegalArgumentException("No such jar or directory: " + path);
        }
        return new ClassContainer(path);
    }

    public Path path() {
        return path;
    }

    public boolean isJar() {
        return Files.isRegularFile(path);
    }

    /** Binary names ({@code a.b.C$D}) of base-version classes, excluding module-info and package-info. */
    public List<String> classNames() {
        List<String> names = new ArrayList<>();
        if (isJar()) {
            try (JarFile jar = new JarFile(path.toFile())) {
                Enumeration<JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    String n = entries.nextElement().getName();
                    if (isBaseClass(n)) {
                        names.add(n.substring(0, n.length() - 6).replace('/', '.'));
                    }
                }
            } catch (IOException e) {
                throw new IllegalStateException("Cannot read " + path, e);
            }
        } else {
            try (Stream<Path> files = Files.walk(path)) {
                files.filter(f -> f.toString().endsWith(".class"))
                        .map(f -> path.relativize(f).toString().replace('\\', '/'))
                        .filter(ClassContainer::isBaseClass)
                        .forEach(n -> names.add(n.substring(0, n.length() - 6).replace('/', '.')));
            } catch (IOException e) {
                throw new IllegalStateException("Cannot read " + path, e);
            }
        }
        return names;
    }

    /** Highest Java release needed by base classes, e.g. 17 for class files of major version 61. */
    public OptionalInt requiredJavaRelease() {
        int max = 0;
        if (isJar()) {
            try (JarFile jar = new JarFile(path.toFile())) {
                Enumeration<JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    JarEntry e = entries.nextElement();
                    if (isBaseClass(e.getName())) {
                        try (InputStream in = jar.getInputStream(e)) {
                            max = Math.max(max, majorVersion(in));
                        }
                    }
                }
            } catch (IOException e) {
                throw new IllegalStateException("Cannot read " + path, e);
            }
        }
        return max == 0 ? OptionalInt.empty() : OptionalInt.of(max - JAVA_1_RELEASE_OFFSET);
    }

    /**
     * Cheap pre-filter before running jdeps: does any class file in this jar contain one of the given byte strings
     * (internal names such as {@code com/fasterxml/jackson/databind/}) in its constant pool?
     */
    public boolean mentionsAny(java.util.Collection<String> internalNameFragments) {
        if (!isJar() || internalNameFragments.isEmpty()) {
            return true;
        }
        List<byte[]> needles = internalNameFragments.stream()
                .map(s -> s.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)).toList();
        try (JarFile jar = new JarFile(path.toFile())) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry e = entries.nextElement();
                if (!e.getName().endsWith(".class")) {
                    continue;
                }
                try (InputStream in = jar.getInputStream(e)) {
                    byte[] bytes = in.readAllBytes();
                    for (byte[] needle : needles) {
                        if (indexOf(bytes, needle) >= 0) {
                            return true;
                        }
                    }
                }
            }
            return false;
        } catch (IOException e) {
            return true; // let jdeps decide
        }
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    public boolean isMultiRelease() {
        if (!isJar()) {
            return false;
        }
        try (JarFile jar = new JarFile(path.toFile())) {
            return jar.isMultiRelease();
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean isBaseClass(String entry) {
        return entry.endsWith(".class") && !entry.startsWith("META-INF/")
                && !entry.endsWith("module-info.class") && !entry.endsWith("package-info.class");
    }

    private static int majorVersion(InputStream in) throws IOException {
        DataInputStream data = new DataInputStream(in);
        if (data.readInt() != CLASS_MAGIC) {
            return 0;
        }
        data.readUnsignedShort();
        return data.readUnsignedShort();
    }
}
