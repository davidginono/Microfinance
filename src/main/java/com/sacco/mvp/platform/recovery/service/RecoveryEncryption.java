package com.sacco.mvp.platform.recovery.service;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

final class RecoveryEncryption {
    private static final int CHUNK=65536;
    private static final int TAG=16;
    private static final byte[] MAGIC="MFREC01".getBytes(StandardCharsets.US_ASCII);
    private static final SecureRandom RANDOM=new SecureRandom();

    private RecoveryEncryption() {}

    static OutputStream encrypt(OutputStream output,SecretKeySpec master,String binding) throws IOException {
        var target=new DataOutputStream(output);
        byte[] salt=new byte[32];
        RANDOM.nextBytes(salt);
        target.write(MAGIC);
        target.write(salt);
        var key=derive(master,salt);
        return new OutputStream() {
            private final byte[] buffer=new byte[CHUNK];
            private int index, used;
            private boolean closed;

            @Override public void write(int value) throws IOException {
                buffer[used++]=(byte)value;
                if (used==CHUNK) frame();
            }

            @Override public void write(byte[] bytes,int offset,int size) throws IOException {
                while (size>0) {
                    int n=Math.min(size,CHUNK-used);
                    System.arraycopy(bytes,offset,buffer,used,n);
                    offset+=n;
                    size-=n;
                    used+=n;
                    if (used==CHUNK) frame();
                }
            }

            private void frame() throws IOException {
                target.writeInt(used);
                target.write(crypt(Cipher.ENCRYPT_MODE,key,binding,index++,used,buffer,used));
                used=0;
            }

            @Override public void close() throws IOException {
                if (closed) return;
                closed=true;
                try {
                    if (used>0) frame();
                    frame();
                } finally {
                    target.close();
                }
            }
        };
    }

    static InputStream decrypt(InputStream input,SecretKeySpec master,String binding) throws IOException {
        var source=new DataInputStream(input);
        if (!Arrays.equals(source.readNBytes(MAGIC.length),MAGIC)) throw new IOException("Unknown archive format");
        byte[] salt=source.readNBytes(32);
        if (salt.length!=32) throw new IOException("Incomplete archive header");
        var key=derive(master,salt);
        return new InputStream() {
            private byte[] chunk=new byte[0];
            private int position, index;
            private boolean end;

            @Override public int read() throws IOException {
                return availableFrame()?chunk[position++]&255:-1;
            }

            @Override public int read(byte[] bytes,int offset,int size) throws IOException {
                if (size==0) return 0;
                if (!availableFrame()) return -1;
                int n=Math.min(size,chunk.length-position);
                System.arraycopy(chunk,position,bytes,offset,n);
                position+=n;
                return n;
            }

            private boolean availableFrame() throws IOException {
                if (position<chunk.length) return true;
                if (end) return false;
                int size=source.readInt();
                if (size<0 || size>CHUNK) throw new IOException("Invalid archive frame");
                byte[] data=source.readNBytes(size+TAG);
                if (data.length!=size+TAG) throw new IOException("Incomplete archive frame");
                chunk=crypt(Cipher.DECRYPT_MODE,key,binding,index++,size,data,data.length);
                position=0;
                if (size==0) {
                    if (source.read()!=-1) throw new IOException("Unexpected data after archive");
                    end=true;
                }
                return !end;
            }

            @Override public void close() throws IOException {source.close();}
        };
    }

    private static SecretKeySpec derive(SecretKeySpec master,byte[] salt) throws IOException {
        try {
            var mac=Mac.getInstance("HmacSHA256");
            mac.init(master);
            mac.update(MAGIC);
            return new SecretKeySpec(mac.doFinal(salt),"AES");
        } catch (GeneralSecurityException failure) {
            throw new IOException("Archive encryption unavailable",failure);
        }
    }

    private static byte[] crypt(int mode,SecretKeySpec key,String binding,int index,int plaintext,byte[] bytes,int size) throws IOException {
        try {
            var cipher=Cipher.getInstance("AES/GCM/NoPadding");
            byte[] nonce=ByteBuffer.allocate(12).putLong(0).putInt(index).array();
            cipher.init(mode,key,new GCMParameterSpec(128,nonce));
            cipher.updateAAD(binding.getBytes(StandardCharsets.UTF_8));
            cipher.updateAAD(ByteBuffer.allocate(8).putInt(index).putInt(plaintext).array());
            return cipher.doFinal(bytes,0,size);
        } catch (GeneralSecurityException failure) {
            throw new IOException("Archive authentication failed",failure);
        }
    }
}
