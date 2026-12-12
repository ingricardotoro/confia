import AxeBuilder from "@axe-core/playwright";
import type { Page } from "@playwright/test";
import { A11Y_TAGS, partitionViolations } from "@confia/config/a11y";
import { paymentId } from "../../mock-api/payments-model.ts";
import { studentId } from "../../mock-api/students-seed.ts";
import { applyPreset, dialog, test } from "../../support/charges.ts";
import { expect, recordedCalls, seedSession } from "../../support/scenario.ts";

// Applying the credit of a student to their open charges, from the statement: the student paid L 2,000.00 by a transfer that no charge received, so the statement
// shows the credit (a person who can read payments sees it), the action opens a dialog with the amount and the charges that would receive it, the confirmation
// applies it once, and then the credit is gone, the history lists the application and the payment shows the charges it covered. Against the SIMULATED API, in the
// scenario `payments-credit`; the order of the payments, the lock and the concurrency are proven by the backend tests, and the permission gate by the component tests
// (the simulator signs in one account that can do everything).
const STATEMENT = `/charges/statement?studentId=${studentId(1)}`;
const TRANSFER = paymentId(5);
const POST_APPLY = (call: { method: string; path: string }) => call.method === "POST" && call.path.endsWith("/credit-applications");
const SAVE = { timeout: 15_000 } as const;

// The page is checked with no dialog open: axe cannot tell the contrast of a text that sits over the overlay of a dialog, and the dialog is checked in the
// component library with its stories in both themes.
async function expectNoBlockingViolations(page: Page): Promise<void> {
  const outcome = await new AxeBuilder({ page }).withTags([...A11Y_TAGS]).analyze();
  expect(partitionViolations(outcome.violations, outcome.incomplete).blocking.map((violation) => violation.id)).toEqual([]);
}

test.describe("applying the credit of a student to their open charges", () => {
  test("shows the credit on the statement, previews the charges that would receive it, applies it once, and then the credit is gone, the history lists it and the payment shows what it covered", async ({
    page,
    request,
    scenarioId,
  }) => {
    await applyPreset(page, scenarioId, "payments-credit");
    await seedSession(page);

    await page.goto(STATEMENT);
    await expect(page.getByRole("heading", { level: 3, name: "Saldo a favor", exact: true })).toBeVisible(SAVE);
    await expect(page.getByText("Saldo a favor disponible")).toBeVisible(SAVE);
    await expect(page.getByText(/2,000\.00/).first()).toBeVisible();
    await expect(page.getByText("Todavía no se ha aplicado saldo a favor")).toBeVisible(SAVE);
    await expectNoBlockingViolations(page);

    // The dialog restates the amount and lists the charges that would receive it, with the figures of the server, and nothing is sent until it is confirmed.
    await page.getByRole("button", { name: /Aplicar saldo a favor en/ }).click();
    await expect(dialog(page).getByText("Monto a aplicar")).toBeVisible();
    await expect(dialog(page).getByRole("row", { name: /1,150\.00/ })).toBeVisible();
    await expect(dialog(page).getByRole("row", { name: /850\.00/ })).toBeVisible();
    expect((await recordedCalls(request, scenarioId)).filter(POST_APPLY)).toHaveLength(0);

    await dialog(page).getByRole("button", { name: "Aplicar saldo a favor" }).click();

    // Applied once: the message is announced, the credit is gone and the history lists the application with the charges that received it.
    await expect(page.getByText(/El saldo a favor se aplicó a los cargos abiertos más antiguos/)).toBeVisible(SAVE);
    expect((await recordedCalls(request, scenarioId)).filter(POST_APPLY)).toHaveLength(1);
    await expect(page.getByText("El estudiante no tiene saldo a favor")).toBeVisible(SAVE);
    await expect(page.getByRole("button", { name: /Aplicar saldo a favor/ })).toHaveCount(0);
    const history = page.getByRole("table", { name: "Aplicaciones de saldo a favor del estudiante" });
    await expect(history.getByRole("row").nth(1)).toContainText("2,000.00", SAVE);
    await expect(history.getByRole("row").nth(1)).toContainText("1,150.00");
    await expectNoBlockingViolations(page);

    // The payment now shows the charges it covered, and nothing of it is left in favor.
    await page.goto(`/payments/${TRANSFER}`);
    await expect(page.getByRole("heading", { level: 2, name: /Pago del/ })).toBeVisible(SAVE);
    await expect(page.getByRole("table", { name: "Cargos a los que se aplicó el pago" })).toContainText("850.00", SAVE);
  });
});
