import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;

import javax.tools.ToolProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/** 同じ入力に対するクラスの再読込と共有を比較する、開発者向けの単独実験。 */
class RuleScaling {
    private static final int SUBJECTS = 100;
    private static final int SAMPLES = 3;

    public static void main(String[] args) throws Exception {
        Path work = Files.createDirectories(Path.of("target", "archunit-scaling"));
        Path classes = compileFixture(work);
        List<ArchRule> rules = new ArrayList<>();
        for (int i = 0; i < SUBJECTS; i++) {
            rules.add(noClasses().that().haveFullyQualifiedName("sample.domain.Subject" + i)
                    .should().dependOnClassesThat().resideInAPackage("sample.infrastructure"));
        }
        measure(classes, rules.subList(0, 10), true);
        measure(classes, rules.subList(0, 10), false);
        System.out.println("rules,shared_import_ms,repeated_import_ms");
        for (int count : List.of(1, 10, SUBJECTS)) {
            List<ArchRule> selected = rules.subList(0, count);
            for (int run = 0; run < SAMPLES; run++) {
                boolean sharedFirst = run % 2 == 0;
                long first = measure(classes, selected, sharedFirst);
                long second = measure(classes, selected, !sharedFirst);
                System.out.printf("%d,%d,%d%n", count, sharedFirst ? first : second, sharedFirst ? second : first);
            }
        }
    }

    private static long measure(Path classes, List<ArchRule> rules, boolean share) {
        long start = System.nanoTime();
        JavaClasses shared = share ? new ClassFileImporter().importPath(classes) : null;
        for (int i = 0; i < rules.size(); i++) {
            JavaClasses input = share ? shared : new ClassFileImporter().importPath(classes);
            boolean violation = rules.get(i).evaluate(input).hasViolation();
            if (violation != (i == 0 || i == SUBJECTS - 1)) {
                throw new IllegalStateException("Unexpected verdict for Subject" + i);
            }
        }
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    private static Path compileFixture(Path work) throws Exception {
        Path store = work.resolve("Store.java");
        Path subjects = work.resolve("Subjects.java");
        Files.writeString(store, "package sample.infrastructure; public class Store {}");
        StringBuilder source = new StringBuilder("package sample.domain;\n");
        for (int i = 0; i < SUBJECTS; i++) {
            boolean violation = i == 0 || i == SUBJECTS - 1;
            source.append("class Subject").append(i).append(violation ? " { sample.infrastructure.Store store; }\n" : " {}\n");
        }
        Files.writeString(subjects, source);
        Path classes = Files.createDirectories(work.resolve("classes"));
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-proc:none", "-d", classes.toString(), store.toString(), subjects.toString());
        if (status != 0) {
            throw new IllegalStateException("Fixture compilation failed");
        }
        return classes;
    }
}
