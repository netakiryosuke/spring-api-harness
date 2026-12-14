package io.github.netakiryosuke.harness.rules.ddd;

import io.github.netakiryosuke.harness.rules.RuleSettings;
import io.github.netakiryosuke.harness.rules.RuleSettings.Key;

import java.util.List;
import java.util.Set;

/** DDDとレイヤー依存、Springの検査で同じ契約型の配置を使う。 */
public final class DomainSettings {
    enum EnumStorage { STRING, ORDINAL, CONVERTER }

    static final Key<List<String>> ENTITIES = Key.list("ddd.entities");
    static final Key<List<String>> VALUES = Key.list("ddd.valueObjects");
    static final Key<List<String>> AGGREGATES = Key.list("ddd.aggregates");
    static final Key<List<String>> SERVICES = Key.list("ddd.services");
    static final Key<List<String>> CLIENTS = Key.list("ddd.externalSdkPackages");
    private static final Key<List<String>> REPOSITORIES = Key.list("ddd.repositories");
    private static final Key<List<String>> PORTS = Key.list("ddd.ports");
    private static final Key<List<String>> PORT_CONTRACTS = Key.list("ddd.portContracts");
    static final Key<EnumStorage> ENUM_STORAGE = new Key<>("ddd.enumStorage", value -> switch (value) {
        case "string" -> EnumStorage.STRING;
        case "ordinal" -> EnumStorage.ORDINAL;
        case "converter" -> EnumStorage.CONVERTER;
        default -> throw new IllegalArgumentException("ddd.enumStorageは string、ordinal、converter のいずれかです");
    });
    static final Set<Key<?>> KEYS = Set.of(ENTITIES, VALUES, AGGREGATES, SERVICES, CLIENTS,
            REPOSITORIES, PORTS, PORT_CONTRACTS, ENUM_STORAGE);

    public static List<String> repositories(RuleSettings settings, String base) {
        return settings.getOrDefault(REPOSITORIES, base == null ? List.of() : List.of(base + ".domain.repository"));
    }

    public static List<String> ports(RuleSettings settings, String base) {
        return settings.getOrDefault(PORTS, List.of(base + ".application.port"));
    }

    public static List<String> portContracts(RuleSettings settings, String base) {
        return settings.getOrDefault(PORT_CONTRACTS, List.of(base + ".application.port.contract"));
    }

    private DomainSettings() {}
}
