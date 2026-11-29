package com.snykrewrite.dashboard.compatibility.artifact;

public class ArtifactUnavailableException extends RuntimeException {

    public ArtifactUnavailableException(String message) {
        super(message);
    }

    public ArtifactUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
