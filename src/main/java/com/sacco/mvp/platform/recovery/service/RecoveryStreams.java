package com.sacco.mvp.platform.recovery.service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.HexFormat;

public final class RecoveryStreams {
    private RecoveryStreams() {}

    public static MessageDigest sha256() {
        try {return MessageDigest.getInstance("SHA-256");}
        catch (java.security.NoSuchAlgorithmException impossible) {throw new IllegalStateException(impossible);}
    }

    public static String hex(MessageDigest digest) {
        return HexFormat.of().formatHex(digest.digest());
    }

    public static long copy(InputStream source,OutputStream destination,long max) throws IOException {
        byte[] buffer=new byte[65536];
        long size=0;
        for (int n;(n=source.read(buffer))!=-1;) {
            size+=n;
            if (size>max) throw new IOException("Recovery size limit exceeded");
            destination.write(buffer,0,n);
        }
        return size;
    }

    public static String hash(InputStream input,long max) throws IOException {
        var digest=sha256();
        copy(input,new DigestOutputStream(OutputStream.nullOutputStream(),digest),max);
        return hex(digest);
    }
}
