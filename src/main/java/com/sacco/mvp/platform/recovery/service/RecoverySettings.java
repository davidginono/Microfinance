package com.sacco.mvp.platform.recovery.service;

import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.crypto.spec.SecretKeySpec;
import java.nio.file.Path;
import java.util.Base64;

@Component
@RequiredArgsConstructor
public class RecoverySettings {
    private final Environment env;

    public boolean enabled() {
        return env.getProperty("app.recovery.enabled",Boolean.class,false);
    }

    public String required(String key) {
        String value=env.getProperty("app.recovery."+key);
        if (value==null || value.isBlank()) throw new IllegalStateException("Recovery configuration is incomplete: "+key);
        return value;
    }

    public String optional(String key,String fallback) {
        return env.getProperty("app.recovery."+key,fallback);
    }

    public Path path(String key) {
        Path path=Path.of(required(key));
        if (!path.isAbsolute()) throw new IllegalStateException("Recovery requires an absolute path: "+key);
        return path.normalize();
    }

    public long limit() {
        long size=env.getProperty("app.recovery.max-bytes",Long.class,536870912L);
        if (size<1048576 || size>4294967296L) throw new IllegalStateException("Invalid recovery archive limit");
        return size;
    }

    public SecretKeySpec key(String id) {
        byte[] decoded=Base64.getDecoder().decode(required("keys."+identifier(id)));
        if (decoded.length!=32) throw new IllegalStateException("Invalid recovery key length");
        return new SecretKeySpec(decoded,"HmacSHA256");
    }

    public static String identifier(String id) {
        if (id==null || !id.matches("[a-z0-9][a-z0-9-]{0,39}")) throw new IllegalArgumentException("Invalid recovery identifier");
        return id;
    }
}
