package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;

import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;

import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Files;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class ArgumentFlowAnalyzerTest {

    private int passed;
    private int failed;
    private List<FlowFact> facts = List.of();
    private Path sourceRoot = Path.of("repositories");

    public static void main(String[] args) {
        Path root = args.length == 0 ? Path.of("repositories") : Path.of(args[0]);
        new ArgumentFlowAnalyzerTest().runAll(root);
    }

    private void runAll(Path root) {
        sourceRoot = root;
        facts = ArgumentFlowAnalyzer.analyze(root);
        run("getCityCode returns DebtorAgent.cityCode", this::getCityCodeReturnsField);
        run("setCityCode writes its parameter into DebtorAgent.cityCode", this::setCityCodeWritesField);
        run("invokeScpayCore argument 2 binds to process parameter 2", this::invokeScpayCoreBindsCityCode);
        run("process argument 2 binds to CMS parameter city", this::processBindsCmsCityParameter);
        run("processPayment local cityCode stays partial", this::processPaymentCityCodeIsPartial);
        run("cityCode symbols stay distinct", this::cityCodeSymbolsStayDistinct);
        run("unresolved call has no target parameter", this::unresolvedCallHasNoTarget);
        run("postalAddress.city is not a flow symbol", this::postalAddressIsAbsent);
        run("same-named locals stay separate", this::sameNamedLocalsStaySeparate);
        run("static field getter is not a field return", this::staticFieldGetterIsRejected);
        run("lambda return is not the enclosing method return", this::lambdaReturnStaysIsolated);
        run("lambda assignment is not an outer setter", this::lambdaAssignmentDoesNotConfirmOuterSetter);
        run("increment and decrement are not a single origin", this::incrementIsNotSingleOrigin);
        run("compound assignment is not a single origin", this::compoundAssignmentIsNotSingleOrigin);
        run("partial origin propagates through a local alias", this::partialOriginPropagatesThroughAlias);
        run("confirmed origin propagates through a direct local alias", this::confirmedOriginPropagatesThroughAlias);
        run("unresolved or unsupported origin stays conservative", this::unresolvedOriginStaysConservative);
        run("string concatenation records each variable operand", this::stringConcatenationRecordsVariableOperands);

        System.out.println();
        System.out.println("Summary: " + passed + " passed, " + failed + " failed");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private void run(String name, Runnable test) {
        try {
            test.run();
            passed++;
            System.out.println("PASS " + name);
        } catch (AssertionError failure) {
            failed++;
            System.out.println("FAIL " + name + ": " + failure.getMessage());
        } catch (Throwable unexpected) {
            failed++;
            System.out.println("FAIL " + name + ": " + unexpected);
        }
    }


    /** Verify the AST line still points to the expected source statement after edits. */
    private void checkSourceLine(FlowFact fact, String expected) {
        try {
            int line = Integer.parseInt(fact.line());
            var lines = Files.readAllLines(sourceRoot.resolve(fact.sourceFile()));
            check(line > 0 && line <= lines.size(), "invalid source line " + fact.line());
            check(lines.get(line - 1).contains(expected),
                "source line " + fact.line() + " did not contain " + expected
                    + ", actual: " + lines.get(line - 1));
        } catch (IOException | NumberFormatException error) {
            throw new AssertionError("Could not inspect evidence source: " + error);
        }
    }

    private void getCityCodeReturnsField() {
        FlowFact fact = only(matches(
            facts,
            FlowStatus.CONFIRMED,
            EvidenceKind.RETURNS_FIELD,
            "PaymentRequest.DebtorAgent",
            "getCityCode("
        ), "getCityCode return");
        check(fact.origin().equals("field com.paymentlens.paymentapi.PaymentRequest.DebtorAgent#cityCode"),
            "origin was " + fact.origin());
        checkSourceLine(fact, "return cityCode;");
        check(fact.sourceFile().endsWith("payment-api/PaymentRequest.java"), "file was " + fact.sourceFile());
    }

    private void setCityCodeWritesField() {
        FlowFact fact = only(matches(
            facts,
            FlowStatus.CONFIRMED,
            EvidenceKind.PARAMETER_TO_FIELD,
            "PaymentRequest.DebtorAgent",
            "setCityCode("
        ), "setCityCode write");
        check(fact.origin().contains("#0#cityCode"), "origin was " + fact.origin());
        check(fact.origin().startsWith("parameter "), "origin was " + fact.origin());
        check(fact.destination().equals("field com.paymentlens.paymentapi.PaymentRequest.DebtorAgent#cityCode"),
            "destination was " + fact.destination());
        checkSourceLine(fact, "this.cityCode = cityCode;");
    }

    private void invokeScpayCoreBindsCityCode() {
        FlowFact fact = only(bindings(
            "PaymentOrchestrator",
            "invokeScpayCore(",
            1,
            "VietnamIbftPreprocessor#process("
        ), "invokeScpayCore binding");
        check(FlowStatus.CONFIRMED == fact.status(), "status was " + fact.status());
        check(fact.origin().contains("invokeScpayCore(") && fact.origin().contains("#1#cityCode"),
            "origin was " + fact.origin());
        check(fact.destination().contains("#1#cityCode"), "destination was " + fact.destination());
        checkSourceLine(fact, "vietnamIbftPreprocessor.process(");
        check(fact.sourceFile().endsWith("payment-orchestrator/PaymentOrchestrator.java"),
            "file was " + fact.sourceFile());
    }

    private void processBindsCmsCityParameter() {
        FlowFact fact = only(bindings(
            "VietnamIbftPreprocessor",
            "process(",
            1,
            "getNameValidationStatus("
        ), "CMS binding");
        check(FlowStatus.CONFIRMED == fact.status(), "status was " + fact.status());
        check(fact.origin().contains("VietnamIbftPreprocessor#process(") && fact.origin().contains("#1#cityCode"),
            "origin was " + fact.origin());
        check(fact.destination().contains("#1#city"), "destination was " + fact.destination());
        check(!fact.destination().contains("#1#cityCode"), "destination was " + fact.destination());
        check("24".equals(fact.line()), "line was " + fact.line());
        check(fact.sourceFile().endsWith("scpay-core/VietnamIbftPreprocessor.java"),
            "file was " + fact.sourceFile());
    }

    private void processPaymentCityCodeIsPartial() {
        List<FlowFact> origins = new ArrayList<>();
        for (FlowFact fact : facts) {
            if (fact.kind() == EvidenceKind.LOCAL_ORIGIN
                    && fact.enclosingClass().contains("PaymentOrchestrator")
                    && fact.enclosingMethod().startsWith("processPayment(")
                    && fact.destination().contains("#cityCode")) {
                origins.add(fact);
            }
        }
        check(origins.size() == 2, "expected two partial origins, got " + origins.size());
        boolean sawNull = false;
        boolean sawGetter = false;
        for (FlowFact fact : origins) {
            check(FlowStatus.PARTIAL == fact.status(), "status was " + fact.status());
            if ("null".equals(fact.origin())) {
                sawNull = true;
                check("20".equals(fact.line()), "null line was " + fact.line());
            }
            if (fact.origin().contains("getCityCode()") && fact.detail().contains("receiverUnresolved")) {
                sawGetter = true;
                check("21".equals(fact.line()), "getter line was " + fact.line());
            }
        }
        check(sawNull, "missing null origin");
        check(sawGetter, "missing getCityCode origin");

        FlowFact binding = only(bindings(
            "PaymentOrchestrator",
            "processPayment(",
            1,
            "invokeScpayCore("
        ), "processPayment binding");
        check(FlowStatus.CONFIRMED == binding.status(), "binding status was " + binding.status());
        check(binding.origin().startsWith("local "), "binding origin was " + binding.origin());
    }

    private void cityCodeSymbolsStayDistinct() {
        String field = "field com.paymentlens.paymentapi.PaymentRequest.DebtorAgent#cityCode";
        String local = null;
        String orchestratorParameter = null;
        String preprocessorParameter = null;
        String cmsParameter = null;
        for (FlowFact fact : facts) {
            if (fact.destination() != null && fact.destination().contains("processPayment(")
                    && fact.destination().contains("#cityCode")) {
                local = fact.destination();
            }
            if (fact.origin() != null && fact.origin().contains("invokeScpayCore(")
                    && fact.origin().contains("#1#cityCode")) {
                orchestratorParameter = fact.origin();
            }
            if (fact.origin() != null && fact.origin().contains("VietnamIbftPreprocessor#process(")
                    && fact.origin().contains("#1#cityCode")) {
                preprocessorParameter = fact.origin();
            }
            if (fact.destination() != null && fact.destination().contains("getNameValidationStatus(")
                    && fact.destination().contains("#1#city")) {
                cmsParameter = fact.destination();
            }
        }
        check(local != null, "missing processPayment local");
        check(orchestratorParameter != null, "missing invokeScpayCore parameter");
        check(preprocessorParameter != null, "missing process parameter");
        check(cmsParameter != null, "missing CMS parameter");
        check(!field.equals(local), field);
        check(!field.equals(orchestratorParameter), field);
        check(!local.equals(orchestratorParameter), local);
        check(!orchestratorParameter.equals(preprocessorParameter), orchestratorParameter);
        check(!preprocessorParameter.equals(cmsParameter), preprocessorParameter);
    }

    private void unresolvedCallHasNoTarget() {
        List<FlowFact> unresolved = ArgumentFlowAnalyzer.analyzeFiles(List.of(unresolvedFixture()));
        FlowFact fact = only(unresolved, "unresolved fixture fact");
        check(FlowStatus.UNRESOLVED == fact.status(), "status was " + fact.status());
        check(EvidenceKind.ARGUMENT_BINDING == fact.kind(), "kind was " + fact.kind());
        check(fact.destination() == null, "destination was " + fact.destination());
        check(Integer.valueOf(0).equals(fact.argumentIndex()), "index was " + fact.argumentIndex());
        check(fact.origin().contains("#0#cityCode"), "origin was " + fact.origin());
        check(fact.enclosingMethod().startsWith("unresolvedFixture("), "method was " + fact.enclosingMethod());
    }

    private void postalAddressIsAbsent() {
        for (FlowFact fact : facts) {
            if (fact.enclosingMethod().startsWith("postalAddressIsAbsent(")) {
                continue;
            }
            String text = String.valueOf(fact.origin()) + " " + String.valueOf(fact.destination())
                + " " + fact.detail();
            check(!text.contains("postalAddress"), "unexpected address flow " + fact);
        }
    }

    private List<FlowFact> bindings(String enclosingClass, String enclosingMethod, int index, String destination) {
        List<FlowFact> matched = new ArrayList<>();
        for (FlowFact fact : facts) {
            if (fact.kind() == EvidenceKind.ARGUMENT_BINDING
                    && fact.enclosingClass().contains(enclosingClass)
                    && fact.enclosingMethod().startsWith(enclosingMethod)
                    && Integer.valueOf(index).equals(fact.argumentIndex())
                    && fact.destination() != null
                    && fact.destination().contains(destination)) {
                matched.add(fact);
            }
        }
        return matched;
    }

    private static List<FlowFact> matches(
        List<FlowFact> source,
        FlowStatus status,
        EvidenceKind kind,
        String enclosingClass,
        String enclosingMethod
    ) {
        List<FlowFact> matched = new ArrayList<>();
        for (FlowFact fact : source) {
            if (fact.status() == status
                    && fact.kind() == kind
                    && fact.enclosingClass().contains(enclosingClass)
                    && fact.enclosingMethod().startsWith(enclosingMethod)) {
                matched.add(fact);
            }
        }
        return matched;
    }

    private static FlowFact only(List<FlowFact> matched, String label) {
        check(matched.size() == 1, label + " count=" + matched.size() + " " + matched);
        return matched.get(0);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private void sameNamedLocalsStaySeparate() {
        List<FlowFact> scoped = ArgumentFlowAnalyzer.analyzeFiles(List.of(source(
            "Scopes.java",
            """
            public class Scopes {
                void sink(String value) {}
                void scopes() {
                    {
                        String cityCode = "blockA";
                        sink(cityCode);
                    }
                    {
                        String cityCode = "blockB";
                        sink(cityCode);
                    }
                }
            }
            """
        )));
        List<FlowFact> origins = factsOf(scoped, FlowStatus.CONFIRMED, EvidenceKind.LOCAL_ORIGIN, "scopes(");
        check(origins.size() == 2, "origin count=" + origins.size() + " " + origins);
        boolean sawA = false;
        boolean sawB = false;
        check(!origins.get(0).destination().equals(origins.get(1).destination()),
            "locals collapsed to " + origins.get(0).destination());
        for (FlowFact fact : origins) {
            if ("literal blockA".equals(fact.origin())) {
                sawA = true;
            }
            if ("literal blockB".equals(fact.origin())) {
                sawB = true;
            }
        }
        check(sawA && sawB, "origins were " + origins);
    }

    private void staticFieldGetterIsRejected() {
        List<FlowFact> host = ArgumentFlowAnalyzer.analyzeFiles(List.of(source(
            "Host.java",
            """
            public class Host {
                static String cityCode;
                String instanceCode;
                String readStatic() { return cityCode; }
                String readInstance() { return instanceCode; }
            }
            """
        )));
        check(matches(host, FlowStatus.CONFIRMED, EvidenceKind.RETURNS_FIELD, "Host", "readStatic(").isEmpty(),
            "static getter produced a confirmed return");
        FlowFact instance = only(matches(
            host,
            FlowStatus.CONFIRMED,
            EvidenceKind.RETURNS_FIELD,
            "Host",
            "readInstance("
        ), "instance getter");
        check(instance.origin().equals("field Host#instanceCode"), "origin was " + instance.origin());
    }

    private void lambdaReturnStaysIsolated() {
        List<FlowFact> host = ArgumentFlowAnalyzer.analyzeFiles(List.of(source(
            "Host.java",
            """
            public class Host {
                String cityCode;
                String read() {
                    java.util.function.Supplier<String> supplier = () -> {
                        return "lambda";
                    };
                    return cityCode;
                }
            }
            """
        )));
        FlowFact fact = only(matches(
            host,
            FlowStatus.CONFIRMED,
            EvidenceKind.RETURNS_FIELD,
            "Host",
            "read("
        ), "lambda isolation");
        check(fact.origin().equals("field Host#cityCode"), "origin was " + fact.origin());
        for (FlowFact other : host) {
            if (other.kind() == EvidenceKind.RETURNS_FIELD && other.enclosingMethod().startsWith("read(")) {
                check(!"literal lambda".equals(other.origin()), "lambda return became a method return");
            }
        }
    }

    private void incrementIsNotSingleOrigin() {
        List<FlowFact> host = ArgumentFlowAnalyzer.analyzeFiles(List.of(source(
            "Host.java",
            """
            public class Host {
                void sink(int value) {}
                void mutate() {
                    int cityCode = 1;
                    cityCode++;
                    cityCode--;
                    sink(cityCode);
                }
            }
            """
        )));
        for (FlowFact fact : host) {
            if (fact.kind() == EvidenceKind.LOCAL_ORIGIN && fact.enclosingMethod().startsWith("mutate(")) {
                check(FlowStatus.CONFIRMED != fact.status(), "confirmed origin " + fact);
            }
            if (fact.kind() == EvidenceKind.ARGUMENT_BINDING
                    && fact.enclosingMethod().startsWith("mutate(")
                    && Integer.valueOf(0).equals(fact.argumentIndex())) {
                check(FlowStatus.PARTIAL == fact.status(), "binding status was " + fact.status());
            }
        }
        boolean sawPartialOrigin = false;
        for (FlowFact fact : host) {
            if (fact.kind() == EvidenceKind.LOCAL_ORIGIN
                    && fact.enclosingMethod().startsWith("mutate(")
                    && FlowStatus.PARTIAL == fact.status()) {
                sawPartialOrigin = true;
            }
        }
        check(sawPartialOrigin, "missing partial origin for mutated local");
    }

    private void lambdaAssignmentDoesNotConfirmOuterSetter() {
        List<FlowFact> host = ArgumentFlowAnalyzer.analyzeFiles(List.of(source(
            "Host.java",
            """
            public class Host {
                String cityCode;
                void setDirect(String cityCode) {
                    this.cityCode = cityCode;
                }
                void setInsideLambda(String cityCode) {
                    Runnable update = () -> {
                        this.cityCode = cityCode;
                    };
                }
            }
            """
        )));
        FlowFact direct = only(matches(
            host,
            FlowStatus.CONFIRMED,
            EvidenceKind.PARAMETER_TO_FIELD,
            "Host",
            "setDirect("
        ), "direct setter");
        check(direct.destination().equals("field Host#cityCode"), "destination was " + direct.destination());
        check(matches(
            host,
            FlowStatus.CONFIRMED,
            EvidenceKind.PARAMETER_TO_FIELD,
            "Host",
            "setInsideLambda("
        ).isEmpty(), "lambda assignment confirmed an outer setter");
    }

    private void compoundAssignmentIsNotSingleOrigin() {
        List<FlowFact> host = ArgumentFlowAnalyzer.analyzeFiles(List.of(source(
            "Host.java",
            """
            public class Host {
                void sink(int value) {}
                void compound() {
                    int cityCode = 1;
                    cityCode += 2;
                    sink(cityCode);
                }
            }
            """
        )));
        boolean sawPartialOrigin = false;
        boolean sawPartialBinding = false;
        for (FlowFact fact : host) {
            if (!fact.enclosingMethod().startsWith("compound(")) {
                continue;
            }
            if (fact.kind() == EvidenceKind.LOCAL_ORIGIN) {
                check(FlowStatus.CONFIRMED != fact.status(), "confirmed origin " + fact);
                if (FlowStatus.PARTIAL == fact.status()) {
                    sawPartialOrigin = true;
                }
            }
            if (fact.kind() == EvidenceKind.ARGUMENT_BINDING && Integer.valueOf(0).equals(fact.argumentIndex())) {
                check(FlowStatus.PARTIAL == fact.status(), "binding status was " + fact.status());
                sawPartialBinding = true;
            }
        }
        check(sawPartialOrigin, "missing partial origin for compound assignment");
        check(sawPartialBinding, "missing partial binding for compound assignment");
    }

    private void partialOriginPropagatesThroughAlias() {
        List<FlowFact> host = ArgumentFlowAnalyzer.analyzeFiles(List.of(source(
            "Host.java",
            """
            public class Host {
                void send(String value) {}
                void aliasPartial(boolean condition, String input) {
                    String cityCode = condition ? input : null;
                    String anotherCityCode = cityCode;
                    send(anotherCityCode);
                }
            }
            """
        )));
        boolean sawCityCode = false;
        boolean sawAlias = false;
        for (FlowFact fact : host) {
            if (fact.kind() != EvidenceKind.LOCAL_ORIGIN || !fact.enclosingMethod().startsWith("aliasPartial(")) {
                continue;
            }
            check(FlowStatus.PARTIAL == fact.status(), "origin upgraded " + fact);
            if (fact.destination().contains("#anotherCityCode")) {
                sawAlias = true;
                check(fact.origin().contains("#cityCode"), "alias origin was " + fact.origin());
            } else if (fact.destination().contains("#cityCode")) {
                sawCityCode = true;
            }
        }
        check(sawCityCode, "missing partial origin for cityCode");
        check(sawAlias, "missing partial origin for anotherCityCode");
        FlowFact binding = only(argumentBindings(host, "aliasPartial(", "send("), "partial alias binding");
        check(FlowStatus.CONFIRMED == binding.status(), "binding status was " + binding.status());
        check(binding.origin().contains("#anotherCityCode"), "binding origin was " + binding.origin());
    }

    private void confirmedOriginPropagatesThroughAlias() {
        List<FlowFact> host = ArgumentFlowAnalyzer.analyzeFiles(List.of(source(
            "Host.java",
            """
            public class Host {
                void send(String value) {}
                void aliasDirect(String input) {
                    String cityCode = input;
                    String anotherCityCode = cityCode;
                    send(anotherCityCode);
                }
            }
            """
        )));
        boolean sawCityCode = false;
        boolean sawAlias = false;
        for (FlowFact fact : host) {
            if (fact.kind() != EvidenceKind.LOCAL_ORIGIN || !fact.enclosingMethod().startsWith("aliasDirect(")) {
                continue;
            }
            check(FlowStatus.CONFIRMED == fact.status(), "origin was not confirmed " + fact);
            if (fact.destination().contains("#anotherCityCode")) {
                sawAlias = true;
                check(fact.origin().contains("#cityCode"), "alias origin was " + fact.origin());
            } else if (fact.destination().contains("#cityCode")) {
                sawCityCode = true;
                check(fact.origin().contains("#0#input"), "cityCode origin was " + fact.origin());
            }
        }
        check(sawCityCode, "missing confirmed origin for cityCode");
        check(sawAlias, "missing confirmed origin for anotherCityCode");
        FlowFact binding = only(argumentBindings(host, "aliasDirect(", "send("), "direct alias binding");
        check(FlowStatus.CONFIRMED == binding.status(), "binding status was " + binding.status());
        check(binding.origin().contains("#anotherCityCode"), "binding origin was " + binding.origin());
    }

    private void unresolvedOriginStaysConservative() {
        List<FlowFact> host = ArgumentFlowAnalyzer.analyzeFiles(List.of(source(
            "Host.java",
            """
            public class Host {
                void send(String value) {}
                void aliasUnresolved(String input) {
                    String cityCode = UnknownType.missing();
                    String anotherCityCode = cityCode;
                    send(anotherCityCode);
                }
                void aliasUnsupported(String input) {
                    String cityCode = String.valueOf(input);
                    String anotherCityCode = cityCode;
                    send(anotherCityCode);
                }
            }
            """
        )));
        boolean sawUnresolved = false;
        boolean sawUnresolvedAlias = false;
        boolean sawUnsupportedAlias = false;
        for (FlowFact fact : host) {
            if (fact.kind() != EvidenceKind.LOCAL_ORIGIN) {
                continue;
            }
            if (fact.enclosingMethod().startsWith("aliasUnresolved(")) {
                check(FlowStatus.CONFIRMED != fact.status(), "unresolved origin confirmed " + fact);
                if (fact.destination().contains("#anotherCityCode")) {
                    sawUnresolvedAlias = true;
                    check(FlowStatus.UNRESOLVED == fact.status(), "alias status was " + fact.status());
                } else if (fact.destination().contains("#cityCode")) {
                    sawUnresolved = true;
                    check(FlowStatus.UNRESOLVED == fact.status(), "source status was " + fact.status());
                }
            }
            if (fact.enclosingMethod().startsWith("aliasUnsupported(")) {
                check(FlowStatus.CONFIRMED != fact.status(), "unsupported origin confirmed " + fact);
                if (fact.destination().contains("#anotherCityCode")) {
                    sawUnsupportedAlias = true;
                    check(FlowStatus.PARTIAL == fact.status(), "alias status was " + fact.status());
                }
            }
        }
        check(sawUnresolved, "missing unresolved origin for cityCode");
        check(sawUnresolvedAlias, "missing unresolved origin for anotherCityCode");
        check(sawUnsupportedAlias, "missing partial origin for unsupported alias");
        FlowFact unresolvedBinding = only(argumentBindings(host, "aliasUnresolved(", "send("), "unresolved alias binding");
        check(FlowStatus.CONFIRMED == unresolvedBinding.status(), "binding status was " + unresolvedBinding.status());
        FlowFact unsupportedBinding = only(argumentBindings(host, "aliasUnsupported(", "send("), "unsupported alias binding");
        check(FlowStatus.CONFIRMED == unsupportedBinding.status(), "binding status was " + unsupportedBinding.status());
    }

    private void stringConcatenationRecordsVariableOperands() {
        List<FlowFact> host = ArgumentFlowAnalyzer.analyzeFiles(List.of(source(
            "Host.java",
            """
            public class Host {
                java.util.Map<String, Boolean> configurations = new java.util.HashMap<>();
                void lookup(String country, String city, String currency) {
                    String key = country + "|" + city + "|" + currency;
                    configurations.get(key);
                }
                void mixed(boolean condition, String input, String currency) {
                    String cityCode = condition ? input : null;
                    String key = cityCode + "|" + currency;
                    String copied = key;
                }
                void unresolvedConcat(String city) {
                    String key = UnknownType.missing() + "|" + city;
                }
            }
            """
        )));
        boolean sawCountry = false;
        boolean sawCity = false;
        boolean sawCurrency = false;
        for (FlowFact fact : host) {
            if (fact.kind() != EvidenceKind.LOCAL_ORIGIN || !fact.enclosingMethod().startsWith("lookup(")) {
                continue;
            }
            check(fact.destination().contains("#key"), "destination was " + fact.destination());
            check(!fact.origin().startsWith("literal"), "literal was reported as a source " + fact);
            check(FlowStatus.CONFIRMED == fact.status(), "status was " + fact.status());
            if (fact.origin().contains("#0#country")) {
                sawCountry = true;
            }
            if (fact.origin().contains("#1#city")) {
                sawCity = true;
            }
            if (fact.origin().contains("#2#currency")) {
                sawCurrency = true;
            }
        }
        check(sawCountry, "country did not contribute to key");
        check(sawCity, "city did not contribute to key");
        check(sawCurrency, "currency did not contribute to key");
        FlowFact lookup = only(argumentBindings(host, "lookup(", "Map#get("), "lookup binding");
        check(FlowStatus.CONFIRMED == lookup.status(), "binding status was " + lookup.status());
        check(lookup.origin().contains("#key"), "binding origin was " + lookup.origin());

        boolean sawPartialOperand = false;
        boolean sawConfirmedCurrency = false;
        for (FlowFact fact : host) {
            if (fact.kind() != EvidenceKind.LOCAL_ORIGIN || !fact.enclosingMethod().startsWith("mixed(")) {
                continue;
            }
            if (fact.destination().contains("#key") && fact.origin().contains("#cityCode")) {
                sawPartialOperand = true;
                check(FlowStatus.PARTIAL == fact.status(), "partial operand upgraded " + fact);
            }
            if (fact.destination().contains("#key") && fact.origin().contains("#2#currency")) {
                sawConfirmedCurrency = true;
                check(FlowStatus.CONFIRMED == fact.status(), "currency status was " + fact.status());
            }
            if (fact.destination().contains("#copied")) {
                check(FlowStatus.CONFIRMED != fact.status(), "copied concatenation confirmed " + fact);
            }
        }
        check(sawPartialOperand, "partial cityCode was not recorded in the concatenation");
        check(sawConfirmedCurrency, "currency was not recorded in the mixed concatenation");

        boolean sawUnresolvedOperand = false;
        boolean sawUnresolvedCity = false;
        for (FlowFact fact : host) {
            if (fact.kind() != EvidenceKind.LOCAL_ORIGIN || !fact.enclosingMethod().startsWith("unresolvedConcat(")) {
                continue;
            }
            if (fact.origin().contains("unresolved call")) {
                sawUnresolvedOperand = true;
                check(FlowStatus.UNRESOLVED == fact.status(), "unresolved operand upgraded " + fact);
            }
            if (fact.origin().contains("#0#city")) {
                sawUnresolvedCity = true;
                check(FlowStatus.CONFIRMED == fact.status(), "resolved operand status was " + fact.status());
            }
        }
        check(sawUnresolvedOperand, "unresolved concatenation operand was not recorded");
        check(sawUnresolvedCity, "city was not recorded beside the unresolved operand");
    }

    private static List<FlowFact> argumentBindings(List<FlowFact> source, String enclosingMethod, String destination) {
        List<FlowFact> matched = new ArrayList<>();
        for (FlowFact fact : source) {
            if (fact.kind() == EvidenceKind.ARGUMENT_BINDING
                    && fact.enclosingMethod().startsWith(enclosingMethod)
                    && Integer.valueOf(0).equals(fact.argumentIndex())
                    && fact.destination() != null
                    && fact.destination().contains(destination)) {
                matched.add(fact);
            }
        }
        return matched;
    }

    private static List<FlowFact> factsOf(
        List<FlowFact> source,
        FlowStatus status,
        EvidenceKind kind,
        String enclosingMethod
    ) {
        List<FlowFact> matched = new ArrayList<>();
        for (FlowFact fact : source) {
            if (fact.status() == status
                    && fact.kind() == kind
                    && fact.enclosingMethod().startsWith(enclosingMethod)) {
                matched.add(fact);
            }
        }
        return matched;
    }

    private static JavaFileObject source(String fileName, String code) {
        return new SimpleJavaFileObject(URI.create("string:///" + fileName), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return code;
            }
        };
    }

    private static JavaFileObject unresolvedFixture() {
        return new SimpleJavaFileObject(URI.create("string:///Fixture.java"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return """
                    public class Fixture {
                        void unresolvedFixture(String cityCode) {
                            UnknownType.missing(cityCode);
                        }
                    }
                    """;
            }
        };
    }
}
