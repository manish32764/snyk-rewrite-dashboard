package com.snykrewrite.dashboard.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Serves the built UI (frontend/dist) from the backend, so the whole dashboard runs on one URL without nginx or a
 * dev server: {@code --dashboard.ui-dir=../frontend/dist}. Every path that is not a file and not the API gets
 * index.html, so client-side routes such as /jars survive a reload. Off unless the property is set (Docker uses nginx).
 */
@Configuration
class UiConfig implements WebMvcConfigurer {

    private final String uiDir;

    UiConfig(@Value("${dashboard.ui-dir:}") String uiDir) {
        this.uiDir = uiDir;
    }

    /** The resource handler never sees the empty path, so "/" is forwarded to the app explicitly. */
    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        if (uiDir != null && !uiDir.isBlank()) {
            registry.addViewController("/").setViewName("forward:/index.html");
        }
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        if (uiDir == null || uiDir.isBlank()) {
            return;
        }
        Path root = Path.of(uiDir).toAbsolutePath().normalize();
        if (!Files.isRegularFile(root.resolve("index.html"))) {
            throw new IllegalStateException("dashboard.ui-dir has no index.html - build the UI first (npm run build): " + root);
        }
        Resource index = new FileSystemResource(root.resolve("index.html"));
        registry.addResourceHandler("/**")
                .addResourceLocations(root.toUri().toString())
                .resourceChain(true)
                .addResolver(new PathResourceResolver() {
                    @Override
                    protected Resource getResource(String resourcePath, Resource location) throws java.io.IOException {
                        Resource file = super.getResource(resourcePath, location);
                        if (file != null) {
                            return file;
                        }
                        // Unknown API and actuator paths stay 404s; everything else is a route of the single-page app.
                        return resourcePath.startsWith("api/") || resourcePath.startsWith("actuator/") ? null : index;
                    }
                });
    }
}
