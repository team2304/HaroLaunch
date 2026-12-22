package com.harolaunch.project;

import static java.util.Map.entry;

import java.io.IOException;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Detects a project's stack from its build files and what they contain. When there are several, the one closest to the
 * project root decides, so a website with a tools folder is still a website.
 */
@Component
public class ProjectAnalyzer {
    static final String UNKNOWN = "Unknown", NO_COMMAND = "See the project files", WEBSITE = "Static website";

    /**
     * @param staticSite      true when index.html is at the project root and nothing has to be built
     * @param directory       folder of the part that is run and deployed, "" for the project root
     * @param buildCommand    null when there is nothing to build, or no single command does it
     * @param outputDirectory relative to {@code directory}; null when hosts find it themselves
     */
    public record Analysis(String language, String framework, String buildTool, String projectType,
                           List<String> detectedFiles, boolean deploymentSupported, Boolean staticSite, String runCommand,
                           String directory, String buildCommand, String outputDirectory, String javaVersion) {
        public Analysis {
            staticSite = Boolean.TRUE.equals(staticSite);
            if (runCommand == null) runCommand = NO_COMMAND;
            if (directory == null) { // stored before these fields existed
                directory = "";
                if ("npm".equals(buildTool)) {
                    buildCommand = "npm run build";
                    outputDirectory = framework.contains("Vite") || framework.equals("Vue") ? "dist" : framework.equals("React") ? "build" : null;
                } else if ("Spring Boot".equals(framework)) buildCommand = "Maven".equals(buildTool) ? "mvn -DskipTests package" : "./gradlew bootJar";
            }
        }
    }

    /** In order of precedence between files in the same folder. */
    private enum Kind { JVM, FLUTTER, NODE, PYTHON, WEBSITE, SCRIPT }

    private static final Map<String, Kind> MAIN_FILES = Map.ofEntries(
            entry("pom.xml", Kind.JVM), entry("build.gradle", Kind.JVM), entry("build.gradle.kts", Kind.JVM),
            entry("settings.gradle", Kind.JVM), entry("settings.gradle.kts", Kind.JVM),
            entry("pubspec.yaml", Kind.FLUTTER), entry("package.json", Kind.NODE),
            entry("manage.py", Kind.PYTHON), entry("requirements.txt", Kind.PYTHON), entry("pyproject.toml", Kind.PYTHON),
            entry("index.html", Kind.WEBSITE), entry("main.py", Kind.SCRIPT), entry("app.py", Kind.SCRIPT));

    private record Framework(String dependency, String name, String type, String output) {}
    /** Most specific first: a Next.js project also depends on React. */
    private static final List<Framework> NODE_FRAMEWORKS = List.of(
            new Framework("next", "Next.js", "FRONTEND", null), new Framework("nuxt", "Nuxt", "FRONTEND", null),
            new Framework("@angular/core", "Angular", "FRONTEND", null), new Framework("@sveltejs/kit", "SvelteKit", "FRONTEND", null),
            new Framework("astro", "Astro", "FRONTEND", "dist"), new Framework("gatsby", "Gatsby", "FRONTEND", "public"),
            new Framework("react-native", "React Native", "UNKNOWN", null), new Framework("electron", "Electron", "UNKNOWN", null),
            new Framework("react-scripts", "React", "FRONTEND", "build"), new Framework("vue", "Vue", "FRONTEND", "dist"),
            new Framework("svelte", "Svelte", "FRONTEND", "dist"), new Framework("react", "React", "FRONTEND", null),
            new Framework("parcel", "Parcel", "FRONTEND", "dist"), new Framework("vite", "Vite", "FRONTEND", "dist"),
            new Framework("@nestjs/core", "NestJS", "BACKEND", null), new Framework("express", "Express", "BACKEND", null),
            new Framework("fastify", "Fastify", "BACKEND", null), new Framework("koa", "Koa", "BACKEND", null));

    private static final Map<String, String> LANGUAGES = Map.ofEntries(
            entry("java", "Java"), entry("kt", "Kotlin"), entry("py", "Python"), entry("ipynb", "Python"), entry("js", "JavaScript"),
            entry("jsx", "JavaScript"), entry("mjs", "JavaScript"), entry("vue", "JavaScript"), entry("svelte", "JavaScript"),
            entry("ts", "TypeScript"), entry("tsx", "TypeScript"), entry("php", "PHP"), entry("rb", "Ruby"), entry("go", "Go"),
            entry("rs", "Rust"), entry("cs", "C#"), entry("dart", "Dart"), entry("swift", "Swift"), entry("c", "C"),
            entry("cpp", "C++"), entry("cc", "C++"), entry("r", "R"), entry("scala", "Scala"));

    private static final Pattern SERVER_PAGE = Pattern.compile(".*\\.(php|jsp|aspx|cshtml|erb)");
    private static final Pattern SPRING_BOOT = Pattern.compile("spring-boot|springframework\\.boot|spring\\.boot");
    private static final Pattern JAVA_VERSION = Pattern.compile(
            "<(?:java\\.version|maven\\.compiler\\.(?:release|source|target)|release|source)>\\s*(?:1\\.)?(\\d+)"
                    + "|JavaLanguageVersion\\.of\\((\\d+)\\)|(?:source|target)Compatibility\\s*=?\\s*['\"]?(?:JavaVersion\\.VERSION_)?(?:1[._])?(\\d+)");
    private static final Pattern PYTHON_WEB = Pattern.compile("\\b(django|fastapi|flask|streamlit)\\b");
    private static final Pattern PYTHON_WEB_IMPORT = Pattern.compile("(?m)^\\s*(?:from|import)\\s+(django|fastapi|flask|streamlit)\\b");
    private static final Pattern FASTAPI_VARIABLE = Pattern.compile("(\\w+)\\s*(?::\\s*FastAPI\\s*)?=\\s*FastAPI\\(");
    private static final Pattern KEY_FILE = Pattern.compile("(?i)(.*/)?(pom\\.xml|(build|settings)\\.gradle(\\.kts)?|mvnw|gradlew|package\\.json"
            + "|(vite|next|nuxt|vue|svelte|astro)\\.config\\.[a-z]+|angular\\.json|index\\.html|_config\\.yml|requirements\\.txt|pyproject\\.toml|manage\\.py|main\\.py|app\\.py"
            + "|AndroidManifest\\.xml|pubspec\\.yaml|Dockerfile|docker-compose\\.ya?ml|\\.github/workflows/[^/]+\\.ya?ml|src/main/(java|kotlin)/.*Application\\.(java|kt))");
    private static final Comparator<String> ROOT_FIRST = Comparator.comparingInt(ProjectAnalyzer::depth).thenComparing(Comparator.naturalOrder());

    private final JsonMapper json;

    public ProjectAnalyzer(JsonMapper json) { this.json = json; }

    public Analysis analyze(ProjectArchive project) throws IOException { return new Inspection(project).analysis(); }

    private static int depth(String path) { return (int) path.chars().filter(c -> c == '/').count(); }

    private static String withoutSlash(String folder) { return folder.isEmpty() ? "" : folder.substring(0, folder.length() - 1); }

    private final class Inspection {
        private final ProjectArchive project;
        private final Set<String> files;

        Inspection(ProjectArchive project) { this.project = project; this.files = project.files(); }

        Analysis analysis() throws IOException {
            String main = null;
            Kind kind = null;
            for (String file : files) {
                Kind candidate = kindOf(file);
                if (candidate == null) continue;
                int closer = main == null ? -1 : Integer.compare(depth(file), depth(main));
                if (closer < 0 || (closer == 0 && candidate.compareTo(kind) < 0)) { main = file; kind = candidate; }
            }
            if (kind == null) return language("").equals("Python") ? python("") : unknownStack();
            String folder = ProjectArchive.folder(main);
            return switch (kind) {
                case JVM -> jvm(folder);
                case FLUTTER -> result("Dart", "Flutter", "pub", "UNKNOWN", false, folder, "flutter run", null, null, null);
                case NODE -> node(main);
                case PYTHON, SCRIPT -> python(folder);
                case WEBSITE -> website(main);
            };
        }

        private Kind kindOf(String file) throws IOException {
            Kind kind = MAIN_FILES.get(ProjectArchive.fileName(file));
            if (kind == Kind.SCRIPT && PYTHON_WEB_IMPORT.matcher(project.text(file)).find()) return Kind.PYTHON;
            // Pages inside a folder are a website of their own only when the project is not written in something else.
            if (kind == Kind.WEBSITE && (files.stream().anyMatch(f -> SERVER_PAGE.matcher(f).matches())
                    || (depth(file) > 0 && !Set.of("JavaScript", "TypeScript", "HTML/CSS", UNKNOWN).contains(language(""))))) return null;
            return kind;
        }

        private Analysis website(String index) {
            String folder = withoutSlash(ProjectArchive.folder(index));
            return new Analysis("HTML/CSS/JavaScript", WEBSITE, "None", "FRONTEND", keyFiles(), true, folder.isEmpty(),
                    "Open " + index + " in a browser", "", null, folder.isEmpty() ? null : folder, null);
        }

        private Analysis jvm(String folder) throws IOException {
            boolean maven = files.contains(folder + "pom.xml");
            String tool = maven ? (files.contains(folder + "mvnw") ? "./mvnw" : "mvn") : files.contains(folder + "gradlew") ? "./gradlew" : "gradle";
            String buildTool = maven ? "Maven" : "Gradle";
            String language = count(folder, "Kotlin") > count(folder, "Java") ? "Kotlin" : "Java";
            if (files.stream().anyMatch(f -> f.startsWith(folder) && f.endsWith("/AndroidManifest.xml")))
                return result(language, "Android", buildTool, "UNKNOWN", false, folder, NO_COMMAND, null, null, null);

            StringBuilder text = new StringBuilder();
            for (String file : files)
                if (file.startsWith(folder) && file.matches("(?:.*/)?(?:pom\\.xml|build\\.gradle(?:\\.kts)?|libs\\.versions\\.toml)")) text.append(project.text(file)).append('\n');
            String build = text.toString();
            String javaVersion = JAVA_VERSION.matcher(build).results().findFirst()
                    .flatMap(match -> Stream.of(match.group(1), match.group(2), match.group(3)).filter(java.util.Objects::nonNull).findFirst()).orElse(null);

            if (!SPRING_BOOT.matcher(build).find()) {
                boolean javaFx = build.contains("javafx");
                return result(language, javaFx ? "JavaFX" : language + " application", buildTool, "UNKNOWN", false, folder,
                        tool + (javaFx ? (maven ? " javafx:run" : " run") : maven ? " package" : " build"), null, null, javaVersion);
            }
            boolean oneModule = maven ? !project.text(folder + "pom.xml").contains("<modules>") : files.stream().anyMatch(f -> f.startsWith(folder + "src/"));
            return result(language, "Spring Boot", buildTool, "BACKEND", true, folder, tool + (!maven ? " bootRun" : oneModule ? " spring-boot:run" : " package"),
                    !oneModule ? null : tool + (maven ? " -DskipTests package" : " bootJar"), null, javaVersion);
        }

        private Analysis node(String main) throws IOException {
            List<String> manifests = files.stream().filter(f -> ProjectArchive.fileName(f).equals("package.json")).sorted(ROOT_FIRST).toList();
            // With a client and a server folder side by side, the client is what can be put online in one step.
            String chosen = main;
            for (String manifest : manifests)
                if (depth(manifest) == depth(main) && framework(read(manifest)).filter(f -> f.type().equals("FRONTEND")).isPresent()) { chosen = manifest; break; }
            String folder = ProjectArchive.folder(chosen);
            JsonNode manifest = read(chosen);
            JsonNode scripts = manifest.path("scripts");
            Optional<Framework> framework = framework(manifest);
            if (framework.isEmpty() && files.contains(folder + "index.html") && !scripts.has("build")) return website(folder + "index.html");
            boolean own = framework.isPresent();
            for (String nested : manifests) // a workspace root names no framework itself
                if (framework.isEmpty() && nested.startsWith(folder)) framework = framework(read(nested)).map(f -> new Framework(f.dependency(), f.name(), f.type(), null));

            String tool = Stream.of("pnpm-lock.yaml:pnpm", "yarn.lock:yarn", "bun.lock:bun", "bun.lockb:bun").map(lock -> lock.split(":"))
                    .filter(lock -> files.contains(folder + lock[0]) || files.contains(lock[0])).map(lock -> lock[1]).findFirst().orElse("npm");
            String start = Stream.of("dev", "start", "serve").filter(scripts::has).findFirst()
                    .map(script -> tool.equals("npm") && script.equals("start") ? " && npm start" : " && " + tool + " run " + script)
                    .or(() -> Stream.of(manifest.path("main").asString(""), "index.js", "server.js", "app.js")
                            .filter(file -> !file.isEmpty() && files.contains(folder + file)).findFirst().map(file -> " && node " + file)).orElse("");
            return result(count(folder, "TypeScript") > count(folder, "JavaScript") ? "TypeScript" : "JavaScript",
                    framework.map(Framework::name).orElse("Node.js"), tool, framework.map(Framework::type).orElse("UNKNOWN"),
                    framework.filter(f -> f.type().equals("FRONTEND")).isPresent(), folder, tool + " install" + start,
                    own && scripts.has("build") ? tool + " run build" : null, framework.map(Framework::output).orElse(null), null);
        }

        private JsonNode read(String manifest) throws IOException {
            try { return json.readTree(project.text(manifest)); }
            catch (JacksonException exception) { return json.createObjectNode(); }
        }

        private Optional<Framework> framework(JsonNode manifest) {
            Function<String, Boolean> uses = name -> manifest.path("dependencies").has(name) || manifest.path("devDependencies").has(name);
            return NODE_FRAMEWORKS.stream().filter(framework -> uses.apply(framework.dependency())).findFirst()
                    .map(framework -> framework.dependency().equals("react") && uses.apply("vite") ? new Framework("react", "React + Vite", "FRONTEND", "dist") : framework);
        }

        private Analysis python(String folder) throws IOException {
            boolean requirements = files.contains(folder + "requirements.txt"), pyproject = files.contains(folder + "pyproject.toml");
            String install = requirements ? "pip install -r requirements.txt" : pyproject ? "pip install ." : "";
            List<String> scripts = files.stream().filter(f -> f.endsWith(".py") && ProjectArchive.folder(f).equals(folder)).map(f -> f.substring(folder.length())).toList();
            String entry = Stream.of("main.py", "app.py", "run.py", "server.py", "app/main.py", "src/main.py").filter(f -> files.contains(folder + f)).findFirst()
                    .orElse(scripts.size() == 1 ? scripts.getFirst() : null);
            String code = entry == null ? "" : project.text(folder + entry);

            Matcher web = PYTHON_WEB.matcher((project.text(folder + "requirements.txt") + project.text(folder + "pyproject.toml")).toLowerCase(Locale.ROOT));
            Matcher imported = PYTHON_WEB_IMPORT.matcher(code);
            String library = files.contains(folder + "manage.py") ? "django" : imported.find() ? imported.group(1) : web.find() ? web.group(1) : "";
            String module = entry == null ? "main" : entry.substring(0, entry.length() - 3).replace('/', '.');
            Matcher variable = FASTAPI_VARIABLE.matcher(code);
            String start = switch (library) {
                case "django" -> "python manage.py runserver";
                case "fastapi" -> code.contains("uvicorn.run(") ? "python " + entry : "uvicorn " + module + ":" + (variable.find() ? variable.group(1) : "app") + " --reload";
                case "flask" -> code.contains(".run(") ? "python " + entry : "flask --app " + module + " run";
                case "streamlit" -> "streamlit run " + (entry == null ? "app.py" : entry);
                default -> entry == null ? "" : "python " + entry;
            };
            String run = Stream.of(install, start).filter(command -> !command.isEmpty()).collect(Collectors.joining(" && "));
            String framework = switch (library) {
                case "django" -> "Django";
                case "fastapi" -> "FastAPI";
                case "flask" -> "Flask";
                case "streamlit" -> "Streamlit";
                default -> entry == null ? "Python project" : "Python application";
            };
            return result("Python", framework, install.isEmpty() ? "None" : "pip", library.isEmpty() ? "UNKNOWN" : "BACKEND", false,
                    folder, run.isEmpty() ? NO_COMMAND : run, null, null, null);
        }

        private Analysis unknownStack() {
            return result(language(""), UNKNOWN, UNKNOWN, "UNKNOWN", false, "", NO_COMMAND, null, null, null);
        }

        private Analysis result(String language, String framework, String buildTool, String type, boolean deployable, String folder,
                                String runCommand, String buildCommand, String output, String javaVersion) {
            String directory = withoutSlash(folder);
            String enter = directory.isEmpty() || runCommand.equals(NO_COMMAND) ? "" : "cd " + (directory.contains(" ") ? '"' + directory + '"' : directory) + " && ";
            return new Analysis(language, framework, buildTool.equals("yarn") ? "Yarn" : buildTool.equals("bun") ? "Bun" : buildTool, type, keyFiles(), deployable, false,
                    enter + runCommand, directory, buildCommand, output, javaVersion);
        }

        private List<String> keyFiles() {
            return files.stream().filter(file -> KEY_FILE.matcher(file).matches()).sorted(ROOT_FIRST).limit(30).toList();
        }

        private long count(String folder, String language) {
            return files.stream().filter(file -> file.startsWith(folder) && language.equals(languageOf(file))).count();
        }

        /** The language most files below a folder are written in. */
        private String language(String folder) {
            Map<String, Long> counts = files.stream().filter(file -> file.startsWith(folder) && languageOf(file) != null)
                    .collect(Collectors.groupingBy(this::languageOf, Collectors.counting()));
            return counts.entrySet().stream().max(Map.Entry.<String, Long>comparingByValue().thenComparing(Map.Entry.comparingByKey())).map(Map.Entry::getKey)
                    .orElse(files.stream().anyMatch(file -> file.endsWith(".html") || file.endsWith(".css")) ? "HTML/CSS" : UNKNOWN);
        }

        private String languageOf(String file) { return LANGUAGES.get(file.substring(file.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT)); }
    }
}
