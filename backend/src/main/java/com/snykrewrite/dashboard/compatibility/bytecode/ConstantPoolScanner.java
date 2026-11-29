package com.snykrewrite.dashboard.compatibility.bytecode;

import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Exact member-level references via {@code javap -v}: every call site and field access a class makes is a
 * Methodref / InterfaceMethodref / Fieldref constant. This is what turns "class X is used" into
 * "method X.foo(I)V is called", i.e. a certain {@code NoSuchMethodError} instead of a guess.
 */
@Component
public class ConstantPoolScanner {

    private static final int CHUNK = 200;
    private static final Pattern THIS_CLASS = Pattern.compile("^\\s*this_class:\\s*#\\d+\\s*//\\s*(\\S+)");
    private static final Pattern REF = Pattern.compile(
            "=\\s+(Methodref|InterfaceMethodref|Fieldref)\\s+#\\d+\\.#\\d+\\s+//\\s+(.+)$");

    private final JdkToolRunner tools;

    public ConstantPoolScanner(JdkToolRunner tools) {
        this.tools = tools;
    }

    /** @param owner binary name with dots; {@code name} is "&lt;init&gt;" for constructors */
    public record MemberRef(String fromClass, String owner, String name, String descriptor, boolean field) {
        public String key() {
            return name + descriptor;
        }
    }

    public List<MemberRef> references(Path container, Collection<String> classNames) {
        List<String> classes = List.copyOf(classNames);
        List<MemberRef> refs = new ArrayList<>();
        for (int i = 0; i < classes.size(); i += CHUNK) {
            List<String> args = new ArrayList<>(List.of("-v", "-cp", container.toString()));
            args.addAll(classes.subList(i, Math.min(classes.size(), i + CHUNK)));
            refs.addAll(parse(tools.run("javap", args).out()));
        }
        return refs;
    }

    static List<MemberRef> parse(String output) {
        List<MemberRef> refs = new ArrayList<>();
        String current = null;
        for (String line : output.split("\\R")) {
            Matcher self = THIS_CLASS.matcher(line);
            if (self.find()) {
                current = self.group(1).replace('/', '.');
                continue;
            }
            Matcher m = REF.matcher(line);
            if (current == null || !m.find()) {
                continue;
            }
            String text = m.group(2).replace("\"", "");
            int colon = text.indexOf(':');
            if (colon < 0 || text.startsWith("[")) {
                continue;
            }
            String ownerAndName = text.substring(0, colon);
            int dot = ownerAndName.lastIndexOf('.');
            if (dot < 0) {
                continue;
            }
            refs.add(new MemberRef(current, ownerAndName.substring(0, dot).replace('/', '.'),
                    ownerAndName.substring(dot + 1), text.substring(colon + 1).trim(), m.group(1).equals("Fieldref")));
        }
        return refs;
    }
}
