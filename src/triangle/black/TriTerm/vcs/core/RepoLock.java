package triangle.black.TriTerm.vcs.core;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.util.HashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 仓库级互斥锁：同一进程内用 ReentrantLock，跨进程再用锁文件上的 FileLock。
 * 拿不到锁立即返回 null（不阻塞调用线程），由调用方提示「已有拉取进行中」。
 */
public final class RepoLock{

    private static final HashMap<String, ReentrantLock> LOCKS = new HashMap<>();

    private final ReentrantLock lock;
    private FileChannel channel;
    private FileLock fileLock;

    private RepoLock(ReentrantLock lock){
        this.lock = lock;
    }

    public static RepoLock tryAcquire(File lockFile) throws IOException{
        String key = lockFile.getCanonicalPath();
        ReentrantLock lock;
        synchronized(LOCKS){
            lock = LOCKS.get(key);
            if(lock == null){
                lock = new ReentrantLock();
                LOCKS.put(key, lock);
            }
        }
        if(!lock.tryLock()) return null;
        RepoLock result = new RepoLock(lock);
        try{
            File parent = lockFile.getParentFile();
            if(parent != null && !parent.isDirectory()) parent.mkdirs();
            result.channel = new RandomAccessFile(lockFile, "rw").getChannel();
            boolean osLockUnavailable = false;
            try{
                result.fileLock = result.channel.tryLock();
            }catch(OverlappingFileLockException e){
                result.release();
                return null;
            }catch(IOException | SecurityException e){
                // 某些文件系统不支持文件锁：退化为进程内互斥
                result.fileLock = null;
                osLockUnavailable = true;
            }
            if(!osLockUnavailable && result.fileLock == null){
                // tryLock 返回 null 说明其他进程持有锁
                result.release();
                return null;
            }
            return result;
        }catch(IOException | RuntimeException e){
            result.release();
            throw e;
        }
    }

    public void release(){
        try{
            if(fileLock != null) fileLock.release();
        }catch(IOException ignored){
        }
        try{
            if(channel != null) channel.close();
        }catch(IOException ignored){
        }
        fileLock = null;
        channel = null;
        if(lock.isHeldByCurrentThread()) lock.unlock();
    }
}