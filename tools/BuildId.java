import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Build id tool for the Tri mod.
 *
 * <p>Usage:
 *   java tools/BuildId.java [prepare|commit|bump|read] [--root &lt;dir&gt;]
 *
 * <ul>
 *   <li>prepare: write BuildInfo.java and META-INF/tri-build.properties using the current id (does not advance build-id.txt).</li>
 *   <li>commit: advance build-id.txt to id + 1 (called after a successful compile).</li>
 *   <li>bump: prepare + commit in one step (manual standalone usage).</li>
 *   <li>read: print the current value of build-id.txt (the id the next compile will use).</li>
 * </ul>
 */
public final class BuildId{

    private static final String DEFAULT_TERM_VERSION = "1.4.0";
    private static final String ID_FILE = "build-id.txt";
    private static final String BUILD_INFO = "src/triangle/black/TriTerm/BuildInfo.java";
    private static final String RESOURCE_FILE = "build/generated/tri-build/META-INF/tri-build.properties";

    private BuildId(){
    }

    public static void main(String[] args) throws Exception{
        String command = "bump";
        Path root = null;

        for(int i = 0; i < args.length; i++){
            String arg = args[i];
            if(arg.equals("--root")){
                if(i + 1 >= args.length) fail("--root requires a directory argument");
                root = Paths.get(args[++i]);
            }else if(arg.startsWith("--root=")){
                root = Paths.get(arg.substring("--root=".length()));
            }else if(arg.equals("prepare") || arg.equals("commit") || arg.equals("bump") || arg.equals("read")){
                command = arg;
            }else if(arg.equals("--help") || arg.equals("-h")){
                System.out.println("usage: java tools/BuildId.java [prepare|commit|bump|read] [--root <dir>]");
                return;
            }else{
                fail("unknown argument: " + arg);
            }
        }

        if(root == null) root = findRoot(Paths.get("").toAbsolutePath());
        root = root.toAbsolutePath().normalize();
        if(!Files.isDirectory(root)) fail("project root not found: " + root);

        switch(command){
            case "read":
                System.out.println(readId(root));
                break;
            case "prepare":
                prepare(root);
                break;
            case "commit":
                commit(root);
                break;
            default:
                prepare(root);
                commit(root);
                break;
        }
    }

    private static void prepare(Path root) throws IOException{
        int id = readId(root);
        String modVersion = readModVersion(root);
        String termVersion = readTermVersion(root);
        write(BuildInfoFile(root), buildInfoSource(termVersion, modVersion, id), StandardCharsets.UTF_8);
        write(resourceFile(root), resourceText(modVersion, id), StandardCharsets.UTF_8);
        System.out.println("build id prepared: " + id + " (next " + (id + 1) + ")");
    }

    private static void commit(Path root) throws IOException{
        int id = readId(root);
        write(root.resolve(ID_FILE), (id + 1) + "\n", StandardCharsets.US_ASCII);
        System.out.println("build id committed: next " + (id + 1));
    }

    private static int readId(Path root) throws IOException{
        Path file = root.resolve(ID_FILE);
        if(!Files.isRegularFile(file)) return 0;
        String text = Files.readString(file, StandardCharsets.UTF_8).trim();
        if(text.isEmpty()) return 0;
        try{
            int value = Integer.parseInt(text);
            if(value < 0) fail("build-id.txt must not be negative");
            return value;
        }catch(NumberFormatException e){
            fail("invalid build-id.txt value: " + text);
            return 0;
        }
    }

    private static String readModVersion(Path root) throws IOException{
        Path mod = root.resolve("mod.hjson");
        if(Files.isRegularFile(mod)){
            String text = Files.readString(mod, StandardCharsets.UTF_8);
            Matcher m = Pattern.compile("(?m)^\\s*version:\\s*([^\\s#]+)\\s*$").matcher(text);
            if(m.find()) return m.group(1).trim();
        }
        String existing = readExistingBuildInfo(root);
        if(existing != null){
            Matcher m = Pattern.compile("MOD_VERSION\\s*=\\s*\"([^\"]*)\"").matcher(existing);
            if(m.find()) return m.group(1);
        }
        return "0.0.0";
    }

    private static String readTermVersion(Path root) throws IOException{
        String existing = readExistingBuildInfo(root);
        if(existing != null){
            Matcher m = Pattern.compile("TERM_VERSION\\s*=\\s*\"([^\"]*)\"").matcher(existing);
            if(m.find()) return m.group(1);
        }
        return DEFAULT_TERM_VERSION;
    }

    private static String readExistingBuildInfo(Path root) throws IOException{
        Path file = BuildInfoFile(root);
        if(!Files.isRegularFile(file)) return null;
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    private static Path BuildInfoFile(Path root){
        return root.resolve(BUILD_INFO);
    }

    private static Path resourceFile(Path root){
        return root.resolve(RESOURCE_FILE);
    }

    private static String buildInfoSource(String termVersion, String modVersion, int id){
        return "package triangle.black.TriTerm;\n"
            + "\n"
            + "/** Build info: generated by tools/BuildId.java before each compile. Do not edit by hand. */\n"
            + "public final class BuildInfo{\n"
            + "\n"
            + "    public static final String TERM_VERSION = \"" + escape(termVersion) + "\";\n"
            + "\n"
            + "    public static final String MOD_VERSION = \"" + escape(modVersion) + "\";\n"
            + "\n"
            + "    public static final int BUILD_ID = " + id + ";\n"
            + "\n"
            + "    /** Returns the compile id at runtime. */\n"
            + "    public static int buildId(){\n"
            + "        return BUILD_ID;\n"
            + "    }\n"
            + "\n"
            + "    private BuildInfo(){}\n"
            + "}\n";
    }

    private static String resourceText(String modVersion, int id){
        return "version=" + modVersion + "\n"
            + "build=" + id + "\n";
    }

    private static String escape(String value){
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static Path findRoot(Path start){
        Path current = start;
        while(current != null){
            if(Files.isRegularFile(current.resolve("mod.hjson"))
                && Files.isRegularFile(current.resolve("build.gradle"))) return current;
            current = current.getParent();
        }
        fail("cannot locate project root (mod.hjson + build.gradle); pass --root <dir>");
        return start;
    }

    private static void write(Path target, String text, java.nio.charset.Charset charset) throws IOException{
        Path parent = target.getParent();
        if(parent != null) Files.createDirectories(parent);
        Path temp = target.resolveSibling(target.getFileName().toString() + ".tmp");
        Files.writeString(temp, text, charset);
        try{
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }catch(IOException e){
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void fail(String message){
        System.err.println("BuildId: " + message);
        System.exit(1);
    }
}