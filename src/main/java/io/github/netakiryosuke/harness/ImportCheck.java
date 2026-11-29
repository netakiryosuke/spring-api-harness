package io.github.netakiryosuke.harness;

import com.puppycrawl.tools.checkstyle.Checker;
import com.puppycrawl.tools.checkstyle.DefaultConfiguration;
import com.puppycrawl.tools.checkstyle.JavaParser;
import com.puppycrawl.tools.checkstyle.api.DetailAST;
import com.puppycrawl.tools.checkstyle.api.FullIdent;
import com.puppycrawl.tools.checkstyle.api.TokenTypes;
import com.puppycrawl.tools.checkstyle.api.AuditEvent;
import com.puppycrawl.tools.checkstyle.api.AuditListener;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

final class ImportCheck implements AuditListener {
    private record Position(int line, int column) {}
    private final Map<Path, Map<Position, String>> imports = new HashMap<>();
    private final Path base;
    private final List<CheckResult.Finding> findings = new ArrayList<>();

    private ImportCheck(Path base) {
        this.base = base;
    }

    static CheckResult evaluate(Path base, List<Path> sources) throws Exception {
        if (sources.isEmpty()) {
            return CheckResult.error(Rule.IMPORTS, "Javaソースがありません");
        }
        var root = new DefaultConfiguration("Checker");
        var tree = new DefaultConfiguration("TreeWalker");
        tree.addChild(new DefaultConfiguration("AvoidStarImport"));
        root.addChild(tree);

        var listener = new ImportCheck(base);
        var checker = new Checker();
        try {
            checker.setModuleClassLoader(Checker.class.getClassLoader());
            checker.setCharset("UTF-8");
            checker.setLocaleLanguage("en");
            checker.setHaltOnException(true);
            checker.configure(root);
            checker.addListener(listener);
            int count = checker.process(sources.stream().map(Path::toFile).toList());
            if (count != listener.findings.size()) {
                return CheckResult.error(Rule.IMPORTS, "Checkstyleの診断件数が一致しません");
            }
            return CheckResult.completed(Rule.IMPORTS, listener.findings);
        } finally {
            checker.destroy();
        }
    }

    @Override
    public void addError(AuditEvent event) {
        if (!event.getSourceName().endsWith(".AvoidStarImportCheck")) {
            throw new IllegalStateException(event.getMessage());
        }
        Path source = Path.of(event.getFileName());
        var path = base.relativize(source).toString().replace(File.separatorChar, '/');
        var finding = new CheckResult.Finding(path, event.getLine(), event.getColumn(), event.getMessage());
        // 行・列は同じ解析結果のASTとの照合だけに使い、承認の識別子には含めない。
        String subject = imports.computeIfAbsent(source, ImportCheck::importSubjects).get(
                new Position(event.getLine(), event.getViolation().getColumnCharIndex()));
        findings.add(subject == null ? finding : finding.identifiedBy(subject, Rule.IMPORTS.fingerprint(path, subject)));
    }

    private static Map<Position, String> importSubjects(Path source) {
        var result = new HashMap<Position, String>();
        try {
            DetailAST unit = JavaParser.parseFile(source.toFile(), JavaParser.Options.WITHOUT_COMMENTS);
            for (DetailAST node = unit.getFirstChild(); node != null; node = node.getNextSibling()) {
                boolean isStatic = node.getType() == TokenTypes.STATIC_IMPORT;
                if (isStatic || node.getType() == TokenTypes.IMPORT) {
                    DetailAST name = node.findFirstToken(TokenTypes.DOT);
                    if (name != null) {
                        String text = FullIdent.createFullIdent(name).getText();
                        result.put(new Position(name.getLineNo(), name.getColumnNo()),
                                (isStatic ? "static " : "") + text);
                    }
                }
            }
        } catch (java.io.IOException | com.puppycrawl.tools.checkstyle.api.CheckstyleException e) {
            throw new IllegalStateException("importの対象を取得できません: " + source, e);
        }
        return result;
    }

    @Override
    public void addException(AuditEvent event, Throwable error) {
        throw new IllegalStateException(event.getFileName(), error);
    }

    @Override public void auditStarted(AuditEvent event) {}
    @Override public void auditFinished(AuditEvent event) {}
    @Override public void fileStarted(AuditEvent event) {}
    @Override public void fileFinished(AuditEvent event) {}
}
