package com.snykrewrite.dashboard.compatibility.workspace;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Builds a {@link SourceIndex} for every module of a workspace (sibling modules count as first party). */
@Component
public class SourceIndexer {

    private static final long MAX_FILE_BYTES = 2_000_000;
    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)", Pattern.MULTILINE);
    private static final Pattern IMPORT = Pattern.compile("^\\s*import\\s+(static\\s+)?([\\w.]+)(\\.\\*)?\\s*;?",
            Pattern.MULTILINE);
    private static final Pattern BLOCK_COMMENT = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);

    public SourceIndex index(Path workspace) {
        List<Path> sources = WorkspaceFiles.find(workspace, p -> {
            String n = p.getFileName().toString();
            return n.endsWith(".java") || n.endsWith(".kt") || n.endsWith(".groovy");
        });
        List<SourceIndex.SourceFile> files = new ArrayList<>(sources.size());
        for (Path source : sources) {
            read(source).ifPresent(files::add);
        }
        return new SourceIndex(workspace, files);
    }

    private java.util.Optional<SourceIndex.SourceFile> read(Path path) {
        try {
            if (Files.size(path) > MAX_FILE_BYTES) {
                return java.util.Optional.empty();
            }
            String text;
            try {
                text = Files.readString(path, StandardCharsets.UTF_8);
            } catch (CharacterCodingException notUtf8) {
                text = Files.readString(path, StandardCharsets.ISO_8859_1);
            }
            // Blank out block comments but keep newlines so line numbers stay correct.
            Matcher comments = BLOCK_COMMENT.matcher(text);
            StringBuilder cleaned = new StringBuilder(text.length());
            while (comments.find()) {
                comments.appendReplacement(cleaned, Matcher.quoteReplacement(comments.group().replaceAll("[^\\n]", " ")));
            }
            comments.appendTail(cleaned);
            String body = cleaned.toString();

            Matcher pkg = PACKAGE.matcher(body);
            String packageName = pkg.find() ? pkg.group(1) : "";
            Set<String> imports = new HashSet<>();
            Set<String> wildcards = new HashSet<>();
            Set<String> statics = new HashSet<>();
            Matcher m = IMPORT.matcher(body);
            while (m.find()) {
                String name = m.group(2);
                boolean isStatic = m.group(1) != null;
                boolean wildcard = m.group(3) != null;
                if (isStatic) {
                    statics.add(name);
                } else if (wildcard) {
                    wildcards.add(name);
                } else {
                    imports.add(name);
                }
            }
            return java.util.Optional.of(new SourceIndex.SourceFile(path, packageName, imports, wildcards, statics, body));
        } catch (IOException e) {
            return java.util.Optional.empty();
        }
    }
}
