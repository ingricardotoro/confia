import AxeBuilder from "@axe-core/playwright";
import type { Page } from "@playwright/test";
import { A11Y_TAGS, partitionViolations } from "@confia/config/a11y";
import { studentId } from "../../mock-api/students-seed.ts";
import { applyPreset, dialog, test } from "../../support/charges.ts";
import { expect, recordedCalls, seedSession } from "../../support/scenario.ts";

// Refunding the credit of a student to a guardian, from the statement: the first student has L 2,000.00 in favor, another person asked an hour ago to refund L 300.00 by
// transfer, and another person asked and a third approved a refund of L 100.00 in cash that waits for its delivery. So the person sees the requests, asks for another
// one of L 500.00 in cash (which they cannot decide themselves: the interface offers no action to approve it), approves the one of the other person, delivers it by
// transfer with a bank and a reference, is told that the cash cannot be delivered without a cashbox of their own, and cancels that one with a reason. Against the
// SIMULATED API, in the scenario `payments-credit-refund`; the lock, the concurrency and the rules of the database are proven by the backend tests, and the permission
// gate by the component tests (the simulator signs in one account that can do everything).
const STATEMENT = `/charges/statement?studentId=${studentId(1)}`;
const POST_REQUEST = (call: { method: string; path: string }) => call.method === "POST" && call.path.endsWith("/credit-refunds");
const POST_APPROVE = (call: { method: string; path: string }) => call.method === "POST" && call.path.endsWith("/approve");
const POST_DELIVER = (call: { method: string; path: string }) => call.method === "POST" && call.path.includes("/deliver-");
const SAVE = { timeout: 15_000 } as const;

// The page is checked with no dialog open: axe cannot tell the contrast of a text that sits over the overlay of a dialog, and the dialog is checked in the
// component library with its stories in both themes.
async function expectNoBlockingViolations(page: Page): Promise<void> {
  const outcome = await new AxeBuilder({ page }).withTags([...A11Y_TAGS]).analyze();
  expect(partitionViolations(outcome.violations, outcome.incomplete).blocking.map((violation) => violation.id)).toEqual([]);
}

test.describe("refunding the credit of a student to a guardian", () => {
  test("requests a refund that the person cannot decide, approves the one of another person, delivers it by transfer, is told the cash needs a cashbox, cancels it, and the statement carries the line", async ({
    page,
    request,
    scenarioId,
  }) => {
    await applyPreset(page, scenarioId, "payments-credit-refund");
    await seedSession(page);

    await page.goto(STATEMENT);
    await expect(page.getByRole("heading", { level: 3, name: "Reembolsos del saldo a favor", exact: true })).toBeVisible(SAVE);
    const refunds = page.getByRole("table", { name: "Solicitudes de reembolso de saldo a favor" });
    await expect(refunds.getByRole("row", { name: /300\.00/ })).toContainText("Pendiente de aprobación", SAVE);
    await expect(refunds.getByRole("row", { name: /100\.00/ })).toContainText("Aprobado, falta entregar");
    await expectNoBlockingViolations(page);

    // The request restates the credit, offers the current guardians of the student and the two methods, and nothing is sent until it is confirmed.
    await page.getByRole("button", { name: /Reembolsar el saldo a favor en/ }).click();
    const form = dialog(page);
    await expect(form.getByText("Saldo a favor disponible", { exact: true })).toBeVisible();
    await form.getByLabel(/Encargado que recibe/).selectOption({ index: 1 });
    await form.getByLabel(/Medio de entrega/).selectOption("CASH");
    await form.getByLabel(/Monto a reembolsar/).fill("500.00");
    await form.getByLabel(/^Motivo/).fill("La familia pidió que se devuelva parte del saldo a favor.");
    expect((await recordedCalls(request, scenarioId)).filter(POST_REQUEST)).toHaveLength(0);
    await form.getByRole("button", { name: "Solicitar reembolso" }).click();

    // Requested once, pending, and with no action to approve it for the person who asked.
    await expect(page.getByText(/La solicitud de reembolso quedó pendiente de aprobación/)).toBeVisible(SAVE);
    expect((await recordedCalls(request, scenarioId)).filter(POST_REQUEST)).toHaveLength(1);
    await expect(refunds.getByRole("row", { name: /500\.00/ })).toContainText("Pendiente de aprobación", SAVE);
    await expect(page.getByRole("button", { name: /Aprobar el reembolso de E-000001/ })).toHaveCount(1);
    await expectNoBlockingViolations(page);

    // The person approves the request of the other one: the amount is reserved and the refund waits for its delivery.
    await page.getByRole("button", { name: /Aprobar el reembolso de E-000001/ }).click();
    await expect(dialog(page).getByText("Transferencia bancaria")).toBeVisible();
    expect((await recordedCalls(request, scenarioId)).filter(POST_APPROVE)).toHaveLength(0);
    await dialog(page).getByRole("button", { name: "Aprobar reembolso" }).click();
    await expect(page.getByText(/El reembolso quedó aprobado y el monto reservado/)).toBeVisible(SAVE);
    expect((await recordedCalls(request, scenarioId)).filter(POST_APPROVE)).toHaveLength(1);
    await expect(refunds.getByRole("row", { name: /300\.00/ })).toContainText("Aprobado, falta entregar", SAVE);
    await expectNoBlockingViolations(page);

    // The transfer is delivered with the bank and the reference, and only then it is delivered.
    await refunds.getByRole("row", { name: /300\.00/ }).getByRole("button", { name: /Marcar entregado el reembolso de E-000001/ }).click();
    const delivery = dialog(page);
    await delivery.getByLabel(/^Banco/).fill("Atlántida");
    await delivery.getByLabel(/Referencia de la transferencia/).fill("TRF-001234");
    expect((await recordedCalls(request, scenarioId)).filter(POST_DELIVER)).toHaveLength(0);
    await delivery.getByRole("button", { name: "Marcar entregado" }).click();
    await expect(page.getByText(/El reembolso quedó entregado. El estado de cuenta y el saldo ya se actualizaron/)).toBeVisible(SAVE);
    expect((await recordedCalls(request, scenarioId)).filter(POST_DELIVER)).toHaveLength(1);
    await expect(refunds.getByRole("row", { name: /300\.00/ })).toContainText("Entregado", SAVE);
    await expect(page.getByText("Banco Atlántida, referencia TRF-001234")).toBeVisible();
    await expectNoBlockingViolations(page);

    // The cash cannot be delivered without a cashbox of the person: the dialog says what to do and nothing changed. The refund is cancelled with a reason instead.
    await refunds.getByRole("row", { name: /100\.00/ }).getByRole("button", { name: /Marcar entregado el reembolso de E-000001/ }).click();
    await dialog(page).getByRole("button", { name: "Marcar entregado" }).click();
    await expect(dialog(page).getByText(/necesita tener su propia caja abierta/)).toBeVisible(SAVE);
    await dialog(page).getByRole("button", { name: "Cancelar" }).click();
    await refunds.getByRole("row", { name: /100\.00/ }).getByRole("button", { name: /Cancelar el reembolso de E-000001/ }).click();
    await dialog(page).getByLabel(/Motivo de la cancelación/).fill("La familia ya no necesita que se devuelva en efectivo.");
    await dialog(page).getByRole("button", { name: "Cancelar reembolso" }).click();
    await expect(page.getByText(/El reembolso quedó cancelado y el monto volvió al saldo a favor disponible/)).toBeVisible(SAVE);
    await expect(refunds.getByRole("row", { name: /100\.00/ })).toContainText("Cancelado", SAVE);
    await expectNoBlockingViolations(page);

    // The statement of the student carries the line of the refund that was delivered.
    await page.goto(STATEMENT);
    await expect(page.getByText(/Reembolso de saldo a favor/).first()).toBeVisible(SAVE);
  });
});
