const fs = require("node:fs");
const { createRequire } = require("node:module");
const { resolve } = require("node:path");

async function inspect(source, cliPath, codes, operationIdPattern) {
  const fromCli = createRequire(resolve(cliPath));
  if (fromCli("@stoplight/spectral-cli/package.json").version !== "6.17.1") {
    throw new Error("Spectral CLI 6.17.1 is required");
  }
  const { Document, Spectral } = fromCli("@stoplight/spectral-core");
  const { Yaml } = fromCli("@stoplight/spectral-parsers");
  const { Resolver } = fromCli("@stoplight/spectral-ref-resolver");
  const { oas } = fromCli("@stoplight/spectral-rulesets");
  const document = new Document(source, Yaml);
  if (!/^3\.(0|1)\.\d+$/.test(document.data?.openapi)) {
    throw new Error("A single OpenAPI 3.0 or 3.1 document is required");
  }
  // External references must not introduce unchecked files or network inputs.
  const rejectExternal = { resolve() { throw new Error("External references are unsupported"); } };
  const resolver = new Resolver({ resolvers: { http: rejectExternal, https: rejectExternal, file: rejectExternal } });
  const spectral = new Spectral({ resolver });
  const rules = Object.fromEntries(codes.map(code => [code, "error"]));
  if (codes.includes("operation-id-pattern")) {
    const { pattern } = fromCli("@stoplight/spectral-functions");
    rules["operation-id-pattern"] = {
      given: "#OperationObject.operationId",
      severity: "error",
      then: { function: pattern, functionOptions: { match: operationIdPattern } },
    };
  }
  spectral.setRuleset({ aliases: oas.aliases, extends: [[oas, "off"]], rules: { ...rules, "oas3-schema": "error" } });
  const findings = [];
  for (const result of await spectral.run(document)) {
    if (!codes.includes(result.code)) {
      throw new Error(`${result.code}: ${result.message}`);
    }
    findings.push({ code: "spectral." + result.code, line: result.range.start.line + 1,
      column: result.range.start.character + 1, message: result.message, target: JSON.stringify(result.path) });
  }
  return findings;
}

inspect(fs.readFileSync(process.argv[2], "utf8"), process.argv[3], process.argv[4].split(","), process.argv[5])
  .then(findings => process.stdout.write(JSON.stringify(findings)))
  .catch(error => {
    console.error(error.errors?.map(item => item.message).join("; ") || error.message || String(error));
    process.exitCode = 1;
  });
