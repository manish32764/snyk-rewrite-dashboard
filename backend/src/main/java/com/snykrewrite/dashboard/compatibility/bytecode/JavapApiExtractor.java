package com.snykrewrite.dashboard.compatibility.bytecode;

import com.snykrewrite.dashboard.compatibility.bytecode.ApiSurface.ClassApi;
import com.snykrewrite.dashboard.compatibility.bytecode.ApiSurface.Member;
import com.snykrewrite.dashboard.compatibility.bytecode.ApiSurface.MemberKind;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds an {@link ApiSurface} with {@code javap -protected -s}: one batched invocation per chunk of classes.
 * Output grammar handled:
 * <pre>
 * public class a.B extends a.C implements a.D, a.E {
 *   public a.B();
 *     descriptor: ()V
 *   protected java.lang.String name;
 *     descriptor: Ljava/lang/String;
 * }
 * </pre>
 */
@Component
public class JavapApiExtractor {

    private static final int CHUNK = 400;
    private static final Pattern HEADER = Pattern.compile(
            "(?:^|\\s)(class|interface|enum|record)\\s+([\\w.$]+)(?:\\s+extends\\s+([\\w.$,\\s]+?))?(?:\\s+implements\\s+([\\w.$,\\s]+?))?\\s*\\{\\s*$");

    private final JdkToolRunner tools;

    public JavapApiExtractor(JdkToolRunner tools) {
        this.tools = tools;
    }

    public ApiSurface extract(ClassContainer container) {
        List<String> classes = container.classNames();
        Map<String, ClassApi> result = new HashMap<>();
        for (int i = 0; i < classes.size(); i += CHUNK) {
            List<String> args = new ArrayList<>(List.of("-protected", "-s", "-cp", container.path().toString()));
            args.addAll(classes.subList(i, Math.min(classes.size(), i + CHUNK)));
            JdkToolRunner.ToolResult r = tools.run("javap", args);
            parse(r.out(), result);
        }
        return new ApiSurface(result);
    }

    static void parse(String javapOutput, Map<String, ClassApi> into) {
        String[] lines = javapOutput.split("\\R");
        Builder current = null;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (current == null) {
                if (!line.isEmpty() && !Character.isWhitespace(line.charAt(0)) && line.endsWith("{")) {
                    current = Builder.fromHeader(line);
                }
                continue;
            }
            if (line.equals("}")) {
                if (current.visible) {
                    into.put(current.name, current.build());
                }
                current = null;
                continue;
            }
            if (line.startsWith("  ") && !line.startsWith("    ") && line.endsWith(";")
                    && i + 1 < lines.length && lines[i + 1].trim().startsWith("descriptor:")) {
                String descriptor = lines[i + 1].trim().substring("descriptor:".length()).trim();
                current.addMember(line.trim(), descriptor);
                i++;
            }
        }
    }

    private static final class Builder {
        private final String name;
        private final String superName;
        private final List<String> interfaces;
        private final boolean isInterface;
        private final boolean visible;
        private final Map<String, Member> members = new LinkedHashMap<>();

        private Builder(String name, String superName, List<String> interfaces, boolean isInterface, boolean visible) {
            this.name = name;
            this.superName = superName;
            this.interfaces = interfaces;
            this.isInterface = isInterface;
            this.visible = visible;
        }

        static Builder fromHeader(String rawHeader) {
            String header = stripGenerics(rawHeader);
            Matcher m = HEADER.matcher(header);
            if (!m.find()) {
                return new Builder("?", null, List.of(), false, false);
            }
            boolean isInterface = m.group(1).equals("interface");
            List<String> extendsList = split(m.group(3));
            List<String> implementsList = split(m.group(4));
            String superName = isInterface || extendsList.isEmpty() ? null : extendsList.getFirst();
            List<String> interfaces = new ArrayList<>(implementsList);
            if (isInterface) {
                interfaces.addAll(extendsList);
            }
            boolean visible = header.startsWith("public ") || header.startsWith("protected ");
            return new Builder(m.group(2), superName, interfaces, isInterface, visible);
        }

        void addMember(String declaration, String descriptor) {
            String decl = stripGenerics(declaration.substring(0, declaration.length() - 1));
            int paren = decl.indexOf('(');
            if (decl.startsWith("static {}")) {
                return;
            }
            MemberKind kind;
            String memberName;
            if (paren >= 0) {
                String beforeParen = decl.substring(0, paren).trim();
                String token = beforeParen.substring(beforeParen.lastIndexOf(' ') + 1);
                boolean constructor = token.equals(name);
                kind = constructor ? MemberKind.CONSTRUCTOR : MemberKind.METHOD;
                memberName = constructor ? "<init>" : token;
            } else {
                int eq = decl.indexOf(" = ");
                String noValue = eq >= 0 ? decl.substring(0, eq) : decl;
                kind = MemberKind.FIELD;
                memberName = noValue.substring(noValue.lastIndexOf(' ') + 1);
            }
            Member member = new Member(memberName, descriptor, kind, declaration);
            members.put(member.key(), member);
        }

        ClassApi build() {
            return new ClassApi(name, superName, interfaces, isInterface, members);
        }

        private static List<String> split(String group) {
            if (group == null || group.isBlank()) {
                return List.of();
            }
            return Arrays.stream(group.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        }
    }

    /** Removes balanced {@code <...>} so generic signatures do not confuse tokenisation. */
    static String stripGenerics(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        int depth = 0;
        for (char c : text.toCharArray()) {
            if (c == '<') {
                depth++;
            } else if (c == '>') {
                depth = Math.max(0, depth - 1);
            } else if (depth == 0) {
                sb.append(c);
            }
        }
        return sb.toString().replaceAll("\\s+", " ");
    }
}
