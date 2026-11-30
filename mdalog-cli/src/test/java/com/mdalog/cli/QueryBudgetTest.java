package com.mdalog.cli;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.query.QueryDispatcher;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Every {@code forms[]} argv in the {@code query-budgets.json} fixture that is a query
 * sub-command, plus every {@code documented_exceptions[]} entry, stays under its
 * {@code max_bytes} through {@link MdalogCli#run}; and every documented sub-command has a budget.
 * Named-query forms (argv[0] with a dot) belong to the named-query budget test.
 *
 * <p>The forms run over the checked-in fixture index, so this shows the output shape stays
 * small; it is not a measurement over a large real log.
 */
class QueryBudgetTest {

    @TestFactory
    List<DynamicTest> everyBudgetedSubCommandFormStaysUnderItsCeilingOrOverTheFixtureIndexOnlyItsShape() throws Exception {
        Path root = CliHarness.fixtureRoot();
        Path budgets = CliHarness.pinnedBudgets();
        String mode = " [fixture index]";
        List<CliHarness.Form> forms = CliHarness.forms(budgets).stream().filter(f -> !f.dotted()).toList();

        List<DynamicTest> tests = new ArrayList<>();
        for (CliHarness.Form f : forms) {
            tests.add(DynamicTest.dynamicTest(f.form() + " <= " + f.maxBytes() + mode, () -> {
                AddCommandTest.Run r = CliHarness.inProcess(root, f.argv());
                long bytes = r.out.getBytes(StandardCharsets.UTF_8).length;
                System.out.println(String.format("[QueryBudgetTest] %-28s %7d B / %6d B  exit %d%s", f.form(), bytes, f.maxBytes(), r.exit, mode));
                assertTrue(bytes <= f.maxBytes(), f.form() + ": " + bytes + " > " + f.maxBytes());
            }));
        }
        tests.add(DynamicTest.dynamicTest("every documented sub-command has a budget entry" + mode, () -> {
            assertTrue(forms.size() >= 9, "expected the 8 sub-command forms plus the --links exception, got " + forms.size());
            Set<String> budgeted = new HashSet<>();
            for (CliHarness.Form f : forms) {
                if (!f.exception()) {
                    budgeted.add(f.argv().get(0));
                }
            }
            for (String sub : QueryDispatcher.SUB_COMMANDS) {
                assertTrue(budgeted.contains(sub), "documented sub-command without a budget entry: " + sub);
            }
        }));
        return tests;
    }
}
