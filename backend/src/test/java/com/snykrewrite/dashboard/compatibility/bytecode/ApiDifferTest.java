package com.snykrewrite.dashboard.compatibility.bytecode;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Drives the javap parser and the differ with real javap output shapes. */
class ApiDifferTest {

    private static final String OLD = """
            Compiled from "Mapper.java"
            public class com.acme.Mapper extends com.acme.Base implements java.io.Serializable {
              public com.acme.Mapper();
                descriptor: ()V
              public <T> T read(java.lang.String, java.lang.Class<T>);
                descriptor: (Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Object;
              public void configure(int);
                descriptor: (I)V
              protected java.lang.String name;
                descriptor: Ljava/lang/String;
              public void inheritedLater();
                descriptor: ()V
            }
            public class com.acme.Base {
              public com.acme.Base();
                descriptor: ()V
            }
            public final class com.acme.Gone {
              public static void run();
                descriptor: ()V
            }
            """;

    private static final String NEW = """
            public class com.acme.Mapper extends com.acme.Base implements java.io.Serializable {
              public com.acme.Mapper();
                descriptor: ()V
              public <T> T read(java.lang.String, java.lang.Class<T>);
                descriptor: (Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Object;
              public void configure(long);
                descriptor: (J)V
            }
            public class com.acme.Base {
              public com.acme.Base();
                descriptor: ()V
              public void inheritedLater();
                descriptor: ()V
            }
            """;

    @Test
    void reportsRemovedClassesMembersAndSignatureChanges() {
        ApiDiff diff = new ApiDiffer().diff(surface(OLD), surface(NEW));

        assertThat(diff.removedClasses()).containsExactly("com.acme.Gone");
        assertThat(diff.removedMembers()).extracting(ApiDiff.RemovedMember::symbol)
                .containsExactlyInAnyOrder("com.acme.Mapper#configure(I)V", "com.acme.Mapper#nameLjava/lang/String;");
        assertThat(diff.removedMembers()).filteredOn(m -> m.member().name().equals("configure"))
                .singleElement().satisfies(m -> assertThat(m.signatureChanged()).isTrue());
    }

    @Test
    void memberMovedToSuperclassIsNotARemoval() {
        ApiDiff diff = new ApiDiffer().diff(surface(OLD), surface(NEW));
        assertThat(diff.removedMembers()).noneMatch(m -> m.member().name().equals("inheritedLater"));
    }

    @Test
    void parsesConstantPoolReferences() {
        String javapV = """
                  this_class: #10                         // com/acme/Client
                   #3 = Methodref          #4.#5         // java/lang/Object."<init>":()V
                  #35 = Methodref          #36.#37       // com/acme/Mapper.configure:(I)V
                  #40 = Fieldref           #41.#42       // com/acme/Mapper.name:Ljava/lang/String;
                """;
        assertThat(ConstantPoolScanner.parse(javapV))
                .extracting(r -> r.fromClass() + "->" + r.owner() + "#" + r.key())
                .containsExactly("com.acme.Client->java.lang.Object#<init>()V",
                        "com.acme.Client->com.acme.Mapper#configure(I)V",
                        "com.acme.Client->com.acme.Mapper#nameLjava/lang/String;");
    }

    @Test
    void parsesJdepsEdges() {
        String out = """
                consumer.jar -> not found
                   com.x.Consumer                   -> com.acme.Gone                      not found
                   com.x.Consumer                   -> java.lang.Object                   java.base
                """;
        assertThat(JdepsAnalyzer.parse(out)).hasSize(2).first().satisfies(e -> {
            assertThat(e.toClass()).isEqualTo("com.acme.Gone");
            assertThat(e.isMissing()).isTrue();
        });
    }

    private static ApiSurface surface(String javap) {
        Map<String, ApiSurface.ClassApi> classes = new HashMap<>();
        JavapApiExtractor.parse(javap, classes);
        return new ApiSurface(classes);
    }
}
