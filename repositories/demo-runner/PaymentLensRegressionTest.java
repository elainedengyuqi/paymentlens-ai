package com.paymentlens.demo;

import com.paymentlens.cms.NameValidationConfig;
import com.paymentlens.orchestrator.PaymentOrchestrator;
import com.paymentlens.paymentapi.PaymentRequest;
import com.paymentlens.scpay.VietnamIbftPreprocessor;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

public class PaymentLensRegressionTest {

    private int passed;
    private int failed;

    public static void main(String[] args) {
        new PaymentLensRegressionTest().runAll();
    }

    private void runAll() {
        run("CMS lookup VN/HANOI/VND contains true", this::cmsHanoiIsTrue);
        run("CMS lookup VN/HCMC/VND contains false", this::cmsHcmcIsFalse);
        run("CMS lookup VN/null/VND is empty", this::cmsMissingCityIsEmpty);
        run("End-to-end VN/HANOI/VND sends Bene Enquiry", this::endToEndHanoiSendsBeneEnquiry);
        run("End-to-end VN/HCMC/VND skips Bene Enquiry", this::endToEndHcmcSkipsBeneEnquiry);
        run("End-to-end VN/null/VND stays in Preprocessor", this::endToEndMissingCityStaysInPreprocessor);

        System.out.println();
        System.out.println("Summary: " + passed + " passed, " + failed + " failed");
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

    private void cmsHanoiIsTrue() {
        NameValidationConfig config = new NameValidationConfig();

        Optional<Boolean> status = config.getNameValidationStatus("VN", "HANOI", "VND");

        check(
            Optional.of(true).equals(status),
            "expected Optional containing true but was " + status
        );
    }

    private void cmsHcmcIsFalse() {
        NameValidationConfig config = new NameValidationConfig();

        Optional<Boolean> status = config.getNameValidationStatus("VN", "HCMC", "VND");

        check(
            Optional.of(false).equals(status),
            "expected Optional containing false but was " + status
        );
    }

    private void cmsMissingCityIsEmpty() {
        NameValidationConfig config = new NameValidationConfig();

        Optional<Boolean> status = config.getNameValidationStatus("VN", null, "VND");

        check(
            Optional.empty().equals(status),
            "expected Optional.empty() but was " + status
        );
    }

    private void endToEndHanoiSendsBeneEnquiry() {
        String output = processPayment("VN", "HANOI", "VND");

        check(
            output.contains("Sending Bene Enquiry to NAPAS..."),
            "expected Bene Enquiry output but was: " + output
        );
    }

    private void endToEndHcmcSkipsBeneEnquiry() {
        String output = processPayment("VN", "HCMC", "VND");

        check(
            output.contains("Skipping NAPAS Bene Enquiry."),
            "expected skipped Bene Enquiry output but was: " + output
        );
    }

    private void endToEndMissingCityStaysInPreprocessor() {
        String output = processPayment("VN", null, "VND");

        check(
            output.contains("Transaction stuck in Preprocessor"),
            "expected preprocessor stop output but was: " + output
        );
    }

    private String processPayment(String countryCode, String cityCode, String currencyCode) {
        NameValidationConfig config = new NameValidationConfig();
        VietnamIbftPreprocessor preprocessor = new VietnamIbftPreprocessor(config);
        PaymentOrchestrator orchestrator = new PaymentOrchestrator(preprocessor);

        PaymentRequest request = new PaymentRequest();
        request.setCountryCode(countryCode);
        request.setCurrencyCode(currencyCode);
        request.setPaymentType("IBFT");

        PaymentRequest.DebtorAgent debtorAgent = new PaymentRequest.DebtorAgent();
        debtorAgent.setCityCode(cityCode);
        request.setDebtorAgent(debtorAgent);

        PrintStream originalOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
            orchestrator.processPayment(request);
            return captured.toString(StandardCharsets.UTF_8);
        } finally {
            System.setOut(originalOut);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
