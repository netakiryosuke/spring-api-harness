package io.github.netakiryosuke.harness.rules.layered;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.CheckResult.Status;
import io.github.netakiryosuke.harness.rules.RuleSetTestSupport;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import javax.tools.ToolProvider;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

class LayeredRulesTest extends RuleSetTestSupport {
    @Test
    void layeredRequiresFourSourceBackedLayersOnlyWhenEnabled() throws Exception {
        Path domain = file("example/domain/model/Order.java", "package example.domain.model; record Order() {}");
        Path application = file("example/application/UseCase.java", "package example.application; class UseCase {}");
        Path metadata = file("example/presentation/package-info.java", "@Deprecated package example.presentation;");
        Path controller = file("example/presentation/http/Controller.java", "package example.presentation.http; class Controller {}");
        Path adapter = file("example/infrastructure/Adapter.java", "package example.infrastructure; class Adapter {}");
        List<Path> complete = List.of(domain, application, metadata, controller, adapter);
        compile(complete);

        String ruleId = "layered.four-layers";
        String option = "layered.requireFourLayers";
        List<Path> incomplete = List.of(domain, application, metadata);
        Assertions.assertEquals(Status.SKIPPED, run(LayeredRules.SET, incomplete, Map.of()).get(ruleId).status());
        Assertions.assertEquals(Status.ERROR, run(LayeredRules.SET, complete, Map.of(option, "yes")).get(ruleId).status());
        Assertions.assertEquals(Status.PASS, run(LayeredRules.SET, complete, Map.of(option, "true")).get(ruleId).status());

        CheckResult missing = run(LayeredRules.SET, incomplete, Map.of(option, "true")).get(ruleId);
        Assertions.assertEquals(Status.FAIL, missing.status(), missing.toString());
        Assertions.assertEquals(Set.of("example.presentation", "example.infrastructure"),
                missing.findings().stream().map(CheckResult.Finding::target).collect(Collectors.toSet()));
        Assertions.assertEquals(2, missing.findings().stream().map(CheckResult.Finding::fingerprint).distinct().count());
    }

    @Test
    void layeredAllowsOnlyConfiguredApplicationPortsAndContractsFromInfrastructure() throws Exception {
        List<Path> sources = List.of(
                file("example/application/gateway/Port.java", "package example.application.gateway; public interface Port {}"),
                file("example/application/contract/Reply.java", "package example.application.contract; public record Reply() {}"),
                file("example/application/Service.java", "package example.application; public class Service {}"),
                file("example/infrastructure/Adapter.java", """
                        package example.infrastructure;
                        class Adapter implements example.application.gateway.Port {
                            example.application.contract.Reply reply;
                            example.application.Service service;
                        }
                        """));
        compile(sources);
        Map<String, CheckResult> runs = run(LayeredRules.SET, sources, Map.of(
                "ddd.ports", "example.application.gateway",
                "ddd.portContracts", "example.application.contract",
                "layered.applicationDtoPackages", "example.application.contract"));
        CheckResult result = runs.get("layered.direction");
        Assertions.assertEquals(1, result.findings().size(), result.toString());
        Assertions.assertTrue(result.findings().getFirst().message().contains("example.application.Service"), result.toString());
        Assertions.assertEquals(Status.PASS, runs.get("layered.application-contract").status());
    }

    @Test
    void identifiesApplicationContractsByTheirDeclaredShape() throws Exception {
        String record = "record OrderCommand(java.util.List<String> items) {}";
        CheckResult.Finding original = contract(record);
        Assertions.assertNotNull(original.fingerprint());
        Assertions.assertEquals(original.fingerprint(), contract("\n" + record).fingerprint());
        for (String changed : List.of(record.replace("items", "lines"), record.replace("String", "Integer"),
                record.replace("items", "items, int count"), record.replace("{}", "{ public int size() { return 1; } }"))) {
            CheckResult.Finding different = contract(changed);
            Assertions.assertEquals(original.target(), different.target());
            Assertions.assertNotEquals(original.fingerprint(), different.fingerprint(), changed);
        }
        String method = "class OrderCommand { int count() { return 1; } }";
        Assertions.assertEquals(contract(method).fingerprint(), contract(method.replace("1", "2")).fingerprint());
        String generic = "class OrderCommand<T extends Number> { T amount; String currency; }";
        String signature = contract(generic).fingerprint();
        Assertions.assertEquals(signature, contract(generic.replace("T amount; String currency;", "String currency; T amount;")).fingerprint());
        Assertions.assertNotEquals(signature, contract(generic.replace("Number", "Integer")).fingerprint());
        Assertions.assertNotEquals(signature, contract(generic.replace("T amount", "private T amount")).fingerprint());
    }

    @Test
    void reorderingRecordComponentsOfTheSameTypeChangesTheContract() throws Exception {
        String original = "record OrderCommand(String from, String to) {}";
        String reordered = "record OrderCommand(String to, String from) {}";
        CheckResult.Finding before = contract(original);
        CheckResult.Finding after = contract(reordered);
        Assertions.assertNotNull(before.fingerprint());
        Assertions.assertNotNull(after.fingerprint());
        Assertions.assertEquals(before.target(), after.target());
        Assertions.assertNotEquals(before.fingerprint(), after.fingerprint());

        String first = "String start() { return from; }";
        String second = "String end() { return to; }";
        Assertions.assertEquals(contract(original.replace("{}", "{" + first + second + "}")).fingerprint(),
                contract(original.replace("{}", "{" + second + first + "}")).fingerprint());
    }

    private CheckResult.Finding contract(String declaration) throws Exception {
        List<Path> sources = List.of(file("example/application/OrderCommand.java", "package example.application;\n" + declaration));
        compile(sources);
        return run(LayeredRules.SET, sources, Map.of()).get("layered.application-contract").findings().getFirst();
    }

    @Test
    void bindsLayerDependenciesToTheAccessInsteadOfItsLineNumber() throws Exception {
        CheckResult.Finding original = dependency("java.nio.file.Files.exists(path);");
        CheckResult.Finding moved = dependency("\n\njava.nio.file.Files.exists(path);");
        Assertions.assertNotNull(original.fingerprint());
        Assertions.assertNotEquals(original.line(), moved.line());
        Assertions.assertEquals(original.target(), moved.target());
        Assertions.assertEquals(original.fingerprint(), moved.fingerprint());
        Assertions.assertNotEquals(original.fingerprint(), dependency("java.nio.file.Files.isDirectory(path);").fingerprint());
    }

    private CheckResult.Finding dependency(String statement) throws Exception {
        List<Path> sources = List.of(file("example/domain/Order.java", """
                package example.domain;
                class Order {
                    void check(java.nio.file.Path path) { %s }
                }
                """.formatted(statement)));
        compile(sources);
        return run(LayeredRules.SET, sources, Map.of()).get("layered.domain-technology").findings().stream()
                .filter(finding -> finding.message().contains("java.nio.file.Files.")).findFirst().orElseThrow();
    }

    @Test
    void layeredFindsApplicationDtosAndCommandsOutsideDedicatedPackages() throws Exception {
        List<Path> sources = List.of(
                file("example/application/CreateOrderCommand.java", """
                        package example.application;
                        record CreateOrderCommand() {}
                        record OrderDto() {}
                        class CustomerDTO {}
                        class CommandHandler {}
                        class DtoMapper {}
                        """),
                file("example/application/usecase/ShipOrderCommand.java",
                        "package example.application.usecase; record ShipOrderCommand() {}"),
                file("example/application/payload/Payload.java", """
                        package example.application.payload;
                        record Payload() {}
                        record PayloadDto() {}
                        """),
                file("example/application/port/contract/PortCommand.java",
                        "package example.application.port.contract; record PortCommand() {}"),
                file("example/application/integration/PortDto.java",
                        "package example.application.integration; record PortDto() {}"),
                file("example/domain/DomainDto.java", "package example.domain; record DomainDto() {}"),
                file("example/presentation/ApiDto.java", "package example.presentation; record ApiDto() {}"));
        compile(sources);
        CheckResult result = run(LayeredRules.SET, sources, Map.of(
                "ddd.portContracts", "example.application.integration",
                "layered.applicationDtoPackages", "example.application.payload")).get("layered.application-contract");
        Assertions.assertEquals(Status.FAIL, result.status(), result.toString());
        Assertions.assertEquals(6, result.findings().size(), result.toString());
        Set<String> names = result.findings().stream().map(CheckResult.Finding::message).collect(Collectors.toSet());
        for (String name : List.of("CreateOrderCommand", "OrderDto", "CustomerDTO", "ShipOrderCommand", "Payload", "PayloadDto")) {
            Assertions.assertTrue(names.stream().anyMatch(message -> message.endsWith("." + name)), names.toString());
        }
        Assertions.assertTrue(result.rule().waivable());
    }

    private void compile(List<Path> sources) {
        List<String> arguments = new ArrayList<>(List.of("-d", base.resolve("classes").toString()));
        sources.stream().map(Path::toString).forEach(arguments::add);
        Assertions.assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(String[]::new)));
    }
}
