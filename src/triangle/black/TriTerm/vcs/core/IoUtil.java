package triangle.black.TriTerm.vcs.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.FileOutputStream;

import triangle.black.TriTerm.vcs.VcsException;

/** 字节流与文件小工具（只用 Java 8 API）。 */
public final class IoUtil{

    private IoUtil(){
    }

    public static void readFully(InputStream in, byte[] buf, int off, int len) throws IOException{
        int done = 0;
        while(done < len){
            int n = in.read(buf, off + done, len - done);
            if(n < 0) throw new IOException("数据意外结束");
            done += n;
        }
    }

    public static byte[] readAll(InputStream in, int maxBytes) throws IOException{
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while((n = in.read(buf)) >= 0){
            if(n == 0) continue;
            if(out.size() + n > maxBytes) throw new VcsException("响应超过大小上限 " + maxBytes + " 字节");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    public static byte[] readFile(File f, int maxBytes) throws IOException{
        FileInputStream in = new FileInputStream(f);
        try{
            if(f.length() > maxBytes) throw new VcsException("文件超过大小上限: " + f.getName());
            return readAll(in, maxBytes);
        }finally{
            in.close();
        }
    }

    public static void writeFile(File f, byte[] data) throws IOException{
        File parent = f.getParentFile();
        if(parent != null && !parent.exists()) parent.mkdirs();
        OutputStream out = new FileOutputStream(f);
        try{
            out.write(data);
        }finally{
            out.close();
        }
    }
}