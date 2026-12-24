package engine;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

public final class LsmStore implements AutoCloseable {
    private final Path dir;
    private final int limit;
    private final TreeMap<String,String> mem = new TreeMap<>();
    private final List<Path> segments = new ArrayList<>();
    private final FileChannel guard;
    private final FileLock lock;
    private long sequence;
    private boolean closed;
    private void ensureOpen() throws IOException {
        if (closed) throw new IOException("Store closed");
    }
    public LsmStore(Path dir,int limit) throws IOException {
        if(limit<1) throw new IllegalArgumentException("limit");
        this.dir=dir; this.limit=limit; Files.createDirectories(dir);
        guard=FileChannel.open(dir.resolve("LOCK"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
        try {
            lock=guard.tryLock(); if(lock==null) throw new IOException("Already open");
            try(var files=Files.list(dir)) {
                segments.addAll(files.filter(p->p.getFileName().toString().matches("[0-9]{19}\\.sst")).sorted().toList());
            }
            if(!segments.isEmpty()) sequence=Long.parseLong(segments.get(segments.size()-1).getFileName().toString().substring(0,19));
            if(!segments.isEmpty())sequence=Math.incrementExact(sequence);
        } catch(IOException|RuntimeException e){guard.close();throw e;}
    }
    public synchronized void put(String key,String value) throws IOException {
        ensureOpen();
        Objects.requireNonNull(key); Objects.requireNonNull(value);
        if(key.length()>10000 || value.length()>10000) throw new IllegalArgumentException("Entry too long");
        mem.put(key,value); if(mem.size()>=limit) flush();
    }
    private TreeMap<String,String> read(Path p) throws IOException {
        TreeMap<String,String> result=new TreeMap<>();
        try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(p)))) {
            int n=in.readInt(); if(n<0) throw new IOException("Invalid count");
            String previous=null;
            for(int i=0;i<n;i++){
                String key=in.readUTF(),value=in.readUTF();
                if(previous!=null&&previous.compareTo(key)>=0)throw new IOException("Unsorted segment");
                result.put(key,value);previous=key;
            }
            if(in.read()!=-1) throw new IOException("Trailing bytes");
        }
        return result;
    }
    private String lookup(Path p, String key) throws IOException {
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(p)))) {
            int n = in.readInt();
            if (n < 0) throw new IOException("Invalid count");
            String found = null;
            String previous = null;
            for (int i = 0; i < n; i++) {
                String current = in.readUTF();
                String value = in.readUTF();
                if (previous != null && previous.compareTo(current) >= 0) throw new IOException("Unsorted segment");
                if (current.equals(key)) found = value;
                previous = current;
            }
            if (in.read() != -1) throw new IOException("Trailing bytes");
            return found;
        }
    }
    public synchronized Optional<String> get(String key) throws IOException {
        ensureOpen();
        Objects.requireNonNull(key);
        if(mem.containsKey(key)) return Optional.of(mem.get(key));
        for(int i=segments.size()-1;i>=0;i--){
            String value=lookup(segments.get(i), key);
            if(value!=null) return Optional.of(value);
        }
        return Optional.empty();
    }
    private Path write(Map<String,String> entries) throws IOException {
        Path target=dir.resolve(String.format(Locale.ROOT,"%019d.sst",sequence));
        sequence=Math.incrementExact(sequence);
        Path tmp=Files.createTempFile(dir,"segment-",".tmp");
        try {
            try(var out=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))){
                out.writeInt(entries.size());
                for(var e:entries.entrySet()){out.writeUTF(e.getKey());out.writeUTF(e.getValue());}
            }
            try(var c=FileChannel.open(tmp,StandardOpenOption.WRITE)){c.force(true);}
            Files.move(tmp,target,StandardCopyOption.ATOMIC_MOVE);
            return target;
        } finally {Files.deleteIfExists(tmp);}
    }
    public synchronized void flush() throws IOException {
        ensureOpen();
        if(mem.isEmpty()) return;
        segments.add(write(mem)); mem.clear();
    }
    public synchronized void compact() throws IOException {
        flush(); if(segments.size()<2) return;
        TreeMap<String,String> merged=new TreeMap<>();
        for(Path p:segments) merged.putAll(read(p));
        Path newest=write(merged);
        List<Path> old=new ArrayList<>(segments); segments.add(newest);
        for(Path p:old){Files.delete(p);segments.remove(p);}
    }
    public synchronized void close() throws IOException {
        if (closed) return;
        try{flush();}finally{closed = true; try{lock.release();}finally{guard.close();}}
    }
}
