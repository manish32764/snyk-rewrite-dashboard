package com.snykrewrite.dashboard.compatibility.domain;

/** What a compatibility finding is about. Mirrors {@code ck_compatibility_finding_kind}. */
public enum FindingKind {
    /** First-party code references a class that no longer exists: compile error / NoClassDefFoundError. */
    REMOVED_CLASS_USED_BY_SOURCE,
    /** First-party code references a method/field/constructor that no longer links: compile error / NoSuchMethodError. */
    REMOVED_MEMBER_USED_BY_SOURCE,
    /** Another jar on the classpath references a removed class: fails at runtime when that path executes. */
    REMOVED_CLASS_USED_BY_DEPENDENCY,
    /** Another jar on the classpath calls a removed member: NoSuchMethodError / NoSuchFieldError at runtime. */
    REMOVED_MEMBER_USED_BY_DEPENDENCY,
    /** The new jar's class files need a newer JDK than the project targets: UnsupportedClassVersionError. */
    JDK_LEVEL_TOO_HIGH,
    /** The new jar references classes that nothing on the classpath provides (and the old one did not). */
    MISSING_TRANSITIVE_CLASS,
    /** The new version was built against a newer version of a dependency than the project resolves. */
    DEPENDENCY_VERSION_CONFLICT,
    /** API removed that nothing in the project appears to use. */
    API_REMOVED_UNUSED,
    MAJOR_VERSION_JUMP,
    /** A step could not run; lowers confidence rather than the verdict. */
    ANALYSIS_LIMITATION
}
