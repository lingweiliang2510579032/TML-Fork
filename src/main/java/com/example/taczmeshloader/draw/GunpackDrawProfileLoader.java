package com.example.taczmeshloader.draw;

import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.*;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.function.Predicate;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Server/common-only, read-only gunpack fallback. Explicit server datapack values override its output. */
public final class GunpackDrawProfileLoader {
    private GunpackDrawProfileLoader() {}
    /** Common/server entry; deliberately does not access GunMod.CLIENT_RESOURCES. */
    public static Map<String,JsonElement> loadActive() throws IOException {
        return load(net.minecraftforge.fml.loading.FMLPaths.GAMEDIR.get(), metadata -> {
            JsonObject dependencies=metadata.getAsJsonObject("dependencies");
            if(dependencies==null)return true;
            for(var dependency:dependencies.entrySet()) {
                final org.apache.maven.artifact.versioning.VersionRange range;
                try { range=org.apache.maven.artifact.versioning.VersionRange.createFromVersionSpec(dependency.getValue().getAsString()); }
                catch(org.apache.maven.artifact.versioning.InvalidVersionSpecificationException ex) {
                    throw new IllegalArgumentException("Invalid gunpack dependency range: "+dependency.getKey(),ex);
                }
                var container=net.minecraftforge.fml.ModList.get().getModContainerById(dependency.getKey());
                if(container.isEmpty() || !range.containsVersion(container.get().getModInfo().getVersion()))return false;
            }
            return true;
        });
    }
    public record Limits(int maxPacks, int maxProfiles, int maxJsonBytes, long maxTotalJsonBytes,
                         int maxProfilePaths, int maxZipEntries, int maxCentralDirectoryBytes, int maxDepth) {
        public Limits {
            if (maxPacks<1 || maxProfiles<1 || maxJsonBytes<1 || maxJsonBytes>16*1024*1024 || maxTotalJsonBytes<1
                    || maxProfilePaths<1 || maxZipEntries<1 || maxCentralDirectoryBytes<1 || maxDepth<1 || maxDepth>64)
                throw new IllegalArgumentException("Invalid gunpack profile limits");
        }
    }
    public static final Limits DEFAULT_LIMITS = new Limits(128,1024,65536,8L*1024*1024,4096,60000,32*1024*1024,16);

    /** Structural gunpack recognition only. Use the predicate overload for TaCZ mod-version dependency parity. */
    public static Map<String,JsonElement> load(Path gameDir) throws IOException {
        return load(gameDir,DEFAULT_LIMITS,metadata->true);
    }
    public static Map<String,JsonElement> load(Path gameDir, Predicate<JsonObject> metadataAccept) throws IOException {
        return load(gameDir,DEFAULT_LIMITS,metadataAccept);
    }
    public static Map<String,JsonElement> load(Path gameDir, Limits limits, Predicate<JsonObject> metadataAccept) throws IOException {
        Objects.requireNonNull(gameDir);Objects.requireNonNull(limits);Objects.requireNonNull(metadataAccept);
        Path root=gameDir.toAbsolutePath().normalize().resolve("tacz");
        if (!Files.exists(root,LinkOption.NOFOLLOW_LINKS)) return Map.of();
        if (Files.isSymbolicLink(root) || !Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Invalid gunpack root: "+root);
        Budget budget=new Budget(limits);List<Path> packs=new ArrayList<>();
        try (DirectoryStream<Path> stream=Files.newDirectoryStream(root)) {
            for(Path p:stream) {
                if(Files.isSymbolicLink(p)) {
                    discoveryWarning(p,"symbolic path");continue;
                }
                boolean participates;
                try {
                    if(Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS))
                        participates=Files.exists(p.resolve("gunpack.meta.json"),LinkOption.NOFOLLOW_LINKS)&&hasDirectoryProfiles(p,limits);
                    else participates=p.getFileName().toString().endsWith(".zip")&&hasZipProfiles(p,limits);
                } catch(IOException ex) {
                    // Discovery has not established extension ownership. Do not fail the world for this archive.
                    discoveryWarning(p,ex.getMessage());continue;
                }
                if(participates)packs.add(p);
                if(packs.size()>limits.maxPacks)throw new IOException("Gunpack count limit exceeded: "+root);
            }
        }
        packs.sort(Comparator.comparing(p->p.getFileName().toString()));
        LinkedHashMap<String,JsonElement> values=new LinkedHashMap<>();Map<String,String> origins=new HashMap<>();
        for(Path pack:packs) {
            if(Files.isDirectory(pack,LinkOption.NOFOLLOW_LINKS))readDirectory(pack,budget,metadataAccept,values,origins);
            else readZip(pack,budget,metadataAccept,values,origins);
        }
        return Collections.unmodifiableMap(values);
    }
    private static final class Budget {
        final Limits limits;long bytes;int profiles,paths;
        Budget(Limits limits){this.limits=limits;}
        void visit(String origin)throws IOException{if(++paths>limits.maxProfilePaths)throw new IOException("Draw profile path count limit exceeded: "+origin);}
    }
    private static JsonObject metadata(JsonElement json,String origin)throws IOException {
        if(!json.isJsonObject())throw new IOException("gunpack.meta.json must be an object: "+origin);
        JsonObject value=json.getAsJsonObject();JsonElement ns=value.get("namespace");
        if(ns==null||!ns.isJsonPrimitive()||!ns.getAsJsonPrimitive().isString()||!validNamespace(ns.getAsString()))
            throw new IOException("Invalid gunpack metadata namespace: "+origin);
        JsonElement dependencies=value.get("dependencies");
        if(dependencies!=null&&!dependencies.isJsonNull()) {
            if(!dependencies.isJsonObject())throw new IOException("Invalid gunpack dependencies: "+origin);
            for(var e:dependencies.getAsJsonObject().entrySet())
                if(!validNamespace(e.getKey())||!e.getValue().isJsonPrimitive()||!e.getValue().getAsJsonPrimitive().isString())
                    throw new IOException("Invalid gunpack dependency entry: "+origin);
        }
        return value;
    }
    private static void readDirectory(Path pack,Budget budget,Predicate<JsonObject> accept,
                                      Map<String,JsonElement> values,Map<String,String> origins)throws IOException {
        if(!hasDirectoryProfiles(pack,budget.limits))return;
        Path base=pack.toRealPath();Path meta=pack.resolve("gunpack.meta.json");requireContained(base,meta);
        JsonObject info=metadata(readFile(meta,budget),meta.toString());if(!accept.test(info))return;
        Path data=pack.resolve("data");if(!Files.exists(data,LinkOption.NOFOLLOW_LINKS))return;requireContained(base,data);
        if(!Files.isDirectory(data,LinkOption.NOFOLLOW_LINKS))throw new IOException("Gunpack data is not a directory: "+data);
        List<Path> namespaces=new ArrayList<>();try(DirectoryStream<Path> stream=Files.newDirectoryStream(data)) {
            for(Path p:stream){if(namespaces.size()>=256)throw new IOException("Gunpack namespace count limit exceeded: "+data);namespaces.add(p);}
        }
        namespaces.sort(Comparator.comparing(p->p.getFileName().toString()));
        for(Path namespace:namespaces) {
            Path profiles=namespace.resolve("tml/draw_profiles");if(!Files.exists(profiles,LinkOption.NOFOLLOW_LINKS))continue;
            requireContained(base,namespace);requireContained(base,namespace.resolve("tml"));requireContained(base,profiles);
            String ns=namespace.getFileName().toString();if(!validNamespace(ns))throw new IOException("Invalid profile namespace: "+namespace);
            if(!Files.isDirectory(profiles,LinkOption.NOFOLLOW_LINKS))throw new IOException("Profiles path is not a directory: "+profiles);
            List<Path> files=new ArrayList<>();
            Files.walkFileTree(profiles,EnumSet.noneOf(FileVisitOption.class),budget.limits.maxDepth+1,new SimpleFileVisitor<>() {
                @Override public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes attrs)throws IOException {
                    budget.visit(dir.toString());requireContained(base,dir);
                    if(!dir.equals(profiles))validateRelative(profiles.relativize(dir).toString().replace(File.separatorChar,'/'),dir.toString());
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path file,BasicFileAttributes attrs)throws IOException {
                    budget.visit(file.toString());requireContained(base,file);
                    if(attrs.isDirectory())throw new IOException("Draw profile depth limit exceeded: "+file);
                    if(!attrs.isRegularFile())throw new IOException("Non-regular draw profile entry: "+file);
                    if(file.getFileName().toString().endsWith(".json"))files.add(file);
                    return FileVisitResult.CONTINUE;
                }
            });
            files.sort(Comparator.comparing(Path::toString));
            for(Path file:files){String path=profiles.relativize(file).toString().replace(File.separatorChar,'/');String id=id(ns,path,file.toString());reserve(id,file.toString(),budget,origins);values.put(id,readFile(file,budget));}
        }
    }
    /** Discover only this extension before imposing its metadata contract on a gunpack. */
    private static boolean hasDirectoryProfiles(Path pack,Limits limits)throws IOException {
        Path data=pack.resolve("data");
        if(!Files.isDirectory(data,LinkOption.NOFOLLOW_LINKS))return false;
        Path base=pack.toRealPath();requireContained(base,data);
        int namespaces=0,visited=0;
        try(DirectoryStream<Path> stream=Files.newDirectoryStream(data)) {
            for(Path namespace:stream) {
                if(++namespaces>256)throw new IOException("Gunpack namespace count limit exceeded: "+data);
                Path profiles=namespace.resolve("tml/draw_profiles");
                if(!Files.exists(profiles,LinkOption.NOFOLLOW_LINKS))continue;
                requireContained(base,namespace);requireContained(base,namespace.resolve("tml"));requireContained(base,profiles);
                if(!Files.isDirectory(profiles,LinkOption.NOFOLLOW_LINKS))throw new IOException("Profiles path is not a directory: "+profiles);
                ArrayDeque<Path> pending=new ArrayDeque<>();pending.add(profiles);
                while(!pending.isEmpty()) {
                    Path dir=pending.removeFirst();
                    if(++visited>limits.maxProfilePaths)throw new IOException("Draw profile path count limit exceeded: "+dir);
                    try(DirectoryStream<Path> children=Files.newDirectoryStream(dir)) {
                        for(Path child:children) {
                            if(++visited>limits.maxProfilePaths)throw new IOException("Draw profile path count limit exceeded: "+child);
                            requireContained(base,child);
                            if(Files.isDirectory(child,LinkOption.NOFOLLOW_LINKS)) {
                                if(profiles.relativize(child).getNameCount()>limits.maxDepth)throw new IOException("Draw profile depth limit exceeded: "+child);
                                pending.add(child);
                            } else if(child.getFileName().toString().endsWith(".json"))return true;
                        }
                    }
                }
            }
        }
        return false;
    }
    private static boolean hasZipProfiles(Path pack,Limits limits)throws IOException {
        checkCentralDirectory(pack,limits);
        try(ZipFile zip=new ZipFile(pack.toFile())) {
            boolean metadata=false,profile=false;int entries=0;
            for(Enumeration<? extends ZipEntry> it=zip.entries();it.hasMoreElements();) {
                ZipEntry entry=it.nextElement();
                if(++entries>limits.maxZipEntries)throw new IOException("ZIP discovery entry limit exceeded");
                if(entry.getName().equals("gunpack.meta.json"))metadata=true;
                if(!entry.isDirectory()&&isProfileCandidate(entry.getName()))profile=true;
                if(metadata&&profile)return true;
            }
            return false;
        }
    }
    private static void discoveryWarning(Path pack,String reason) {
        org.slf4j.LoggerFactory.getLogger(GunpackDrawProfileLoader.class)
                .warn("Skipped gunpack during TML draw-profile discovery: {} ({})",pack,reason);
    }
    private static void requireContained(Path base,Path path)throws IOException {
        if(Files.isSymbolicLink(path)||!path.toRealPath().startsWith(base))throw new IOException("Gunpack path escapes pack or is symbolic: "+path);
    }
    private static void readZip(Path pack,Budget budget,Predicate<JsonObject> accept,
                               Map<String,JsonElement> values,Map<String,String> origins)throws IOException {
        checkCentralDirectory(pack,budget.limits);
        try(ZipFile zip=new ZipFile(pack.toFile())) {
            ZipEntry meta=null;boolean duplicateMeta=false;List<ZipEntry> profiles=new ArrayList<>();int entries=0;
            for(Enumeration<? extends ZipEntry> it=zip.entries();it.hasMoreElements();) {
                ZipEntry entry=it.nextElement();if(++entries>budget.limits.maxZipEntries)throw new IOException("ZIP entry limit exceeded: "+pack);
                String path=entry.getName();if(path.equals("gunpack.meta.json")){if(meta!=null)duplicateMeta=true;meta=entry;}
                if(!entry.isDirectory()&&isProfileCandidate(path)){budget.visit(pack+"!"+path);profiles.add(entry);}
            }
            if(meta==null||profiles.isEmpty())return; // Unrelated packs do not participate in this extension.
            if(duplicateMeta)throw new IOException("Duplicate gunpack metadata: "+pack);
            String metaOrigin=pack+"!gunpack.meta.json";JsonObject info;
            try(InputStream in=zip.getInputStream(meta)){info=metadata(readJson(in,meta.getSize(),metaOrigin,budget),metaOrigin);}
            if(!accept.test(info))return;
            profiles.sort(Comparator.comparing(ZipEntry::getName));
            for(ZipEntry entry:profiles) {
                String path=entry.getName(),origin=pack+"!"+path;String normalized=path.replace('\\','/');
                if(!path.equals(normalized)||!path.startsWith("data/"))throw new IOException("Invalid draw profile ZIP path: "+origin);
                int namespaceEnd=path.indexOf('/',5);if(namespaceEnd<0||!path.startsWith("/tml/draw_profiles/",namespaceEnd))throw new IOException("Invalid draw profile ZIP layout: "+origin);
                String ns=path.substring(5,namespaceEnd),relative=path.substring(namespaceEnd+19);
                String id=id(ns,relative,origin);reserve(id,origin,budget,origins);
                try(InputStream in=zip.getInputStream(entry)){values.put(id,readJson(in,entry.getSize(),origin,budget));}
            }
        }
    }
    private static boolean isProfileCandidate(String name) {
        String n=name.replace('\\','/');return n.endsWith(".json")&&n.contains("/tml/draw_profiles/")
                &&(n.startsWith("data/")||n.startsWith("/data/")||n.contains("../data/"));
    }
    private static String id(String namespace,String path,String origin)throws IOException {
        if(!validNamespace(namespace)||!path.endsWith(".json"))throw new IOException("Invalid draw profile identifier: "+origin);
        String relative=path.substring(0,path.length()-5);validateRelative(relative,origin);return namespace+":"+relative;
    }
    private static boolean validNamespace(String s){return !s.equals(".")&&!s.equals("..")&&s.matches("[a-z0-9_.-]+");}
    private static void validateRelative(String value,String origin)throws IOException {
        if(!value.matches("[a-z0-9_./-]+"))throw new IOException("Invalid draw profile path: "+origin);
        for(String segment:value.split("/",-1))if(segment.isEmpty()||segment.equals(".")||segment.equals(".."))throw new IOException("Invalid draw profile path segment: "+origin);
    }
    private static void reserve(String id,String origin,Budget budget,Map<String,String> origins)throws IOException {
        if(++budget.profiles>budget.limits.maxProfiles)throw new IOException("Draw profile count limit exceeded: "+origin);
        String old=origins.putIfAbsent(id,origin);if(old!=null)throw new IOException("Conflicting draw profile "+id+": "+old+" and "+origin);
    }
    private static JsonElement readFile(Path path,Budget budget)throws IOException {
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("Not a regular profile/metadata file: "+path);
        try(InputStream in=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)){return readJson(in,Files.size(path),path.toString(),budget);}
    }
    private static JsonElement readJson(InputStream in,long declared,String origin,Budget budget)throws IOException {
        long remaining=budget.limits.maxTotalJsonBytes-budget.bytes;
        int limit=(int)Math.min(budget.limits.maxJsonBytes,Math.max(0,remaining));
        if(limit<1||declared>limit)throw new IOException("Draw profile JSON size/total limit exceeded: "+origin);
        byte[] bytes=in.readNBytes(limit+1);if(bytes.length>limit)throw new IOException("Draw profile JSON size/total limit exceeded: "+origin);budget.bytes+=bytes.length;
        try {
            String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            JsonReader reader=new JsonReader(new StringReader(text));reader.setLenient(false);JsonElement value=json(reader,0,budget.limits.maxDepth);
            if(reader.peek()!=JsonToken.END_DOCUMENT)throw new IOException();return value;
        } catch(IOException|IllegalArgumentException|IllegalStateException ex){throw new IOException("Invalid strict UTF-8 JSON: "+origin);}
    }
    private static JsonElement json(JsonReader reader,int depth,int maxDepth)throws IOException {
        if(depth>maxDepth)throw new IOException("JSON depth limit");
        return switch(reader.peek()) {
            case BEGIN_OBJECT -> {reader.beginObject();JsonObject object=new JsonObject();while(reader.hasNext()){String key=reader.nextName();if(object.has(key))throw new IOException("Duplicate JSON key");object.add(key,json(reader,depth+1,maxDepth));}reader.endObject();yield object;}
            case BEGIN_ARRAY -> {reader.beginArray();JsonArray array=new JsonArray();while(reader.hasNext())array.add(json(reader,depth+1,maxDepth));reader.endArray();yield array;}
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            case NULL -> {reader.nextNull();yield JsonNull.INSTANCE;}
            default -> throw new IOException("Invalid JSON token");
        };
    }
    /** Bounds central-directory allocation before ZipFile opens; ZIP64/multidisk are explicitly unsupported. */
    private static void checkCentralDirectory(Path path,Limits limits)throws IOException {
        try(SeekableByteChannel channel=Files.newByteChannel(path,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)) {
            long size=channel.size();int tail=(int)Math.min(size,65557);ByteBuffer b=ByteBuffer.allocate(tail).order(ByteOrder.LITTLE_ENDIAN);channel.position(size-tail);while(b.hasRemaining())if(channel.read(b)<0)throw new EOFException("Truncated ZIP: "+path);
            int end=-1;for(int i=tail-22;i>=0;i--)if(b.getInt(i)==0x06054b50&&i+22+Short.toUnsignedInt(b.getShort(i+20))==tail){end=i;break;}
            if(end<0)throw new IOException("Invalid ZIP central directory: "+path);
            int entries=Short.toUnsignedInt(b.getShort(end+10));long bytes=Integer.toUnsignedLong(b.getInt(end+12)),offset=Integer.toUnsignedLong(b.getInt(end+16));
            if(b.getShort(end+4)!=0||b.getShort(end+6)!=0||Short.toUnsignedInt(b.getShort(end+8))!=entries||entries==65535||bytes==0xffffffffL||offset==0xffffffffL)
                throw new IOException("ZIP64/multidisk gunpack unsupported: "+path);
            if(entries>limits.maxZipEntries||bytes>limits.maxCentralDirectoryBytes||offset+bytes>size-tail+end)
                throw new IOException("ZIP central-directory limit/layout exceeded: "+path);
        }
    }
}
