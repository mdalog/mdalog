package com.mdalog.cli;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Every dotted form in the {@code query-budgets.json} fixture answers within its
 * {@code max_bytes} ceiling, measured as stdout bytes through the shipped tree
 * ({@link MdalogCli#run}); stderr is discarded and an error exit still counts.
 *
 * <p>The forms run over the checked-in fixture index, so this shows the output shape stays
 * small; it is not a measurement over a large real log.
 */
class NamedQueryBudgetTest {

    @TestFactory
    List<DynamicTest> everyDottedFormStaysUnderItsCeilingOrOverTheFixtureIndexOnlyItsShape() throws Exception {
        Path root = CliHarness.fixtureRoot();
        Path budgets = CliHarness.pinnedBudgets();
        String mode = " [fixture index]";
        List<DynamicTest> tests = new ArrayList<>();
        for (CliHarness.Form f : CliHarness.forms(budgets)) {
            if (!f.dotted() || f.exception()) {
                continue;
            }
            tests.add(DynamicTest.dynamicTest(f.form() + " <= " + f.maxBytes() + mode, () -> {
                AddCommandTest.Run java = CliHarness.inProcess(root, f.argv());
                long bytes = java.out.getBytes(StandardCharsets.UTF_8).length;
                assertTrue(bytes <= f.maxBytes(), f.form() + ": " + bytes + " bytes over the " + f.maxBytes() + " ceiling");
            }));
        }
        return tests;
    }
}
