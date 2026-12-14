import AxeBuilder from "@axe-core/playwright";
import type { Page } from "@playwright/test";
import { A11Y_TAGS, partitionViolations } from "@confia/config/a11y";
import { studentId } from "../../mock-api/students-seed.ts";
import { applyPreset, dialog, test } from "../../support/charges.ts";
import { expect, recordedCalls, seedSession } from "../../support/scenario.ts";

// Transferring the credit of a student to a sibling, from the statement: the first student has L 2,000.00 in favor, their sibling (the second student) has open charges,
// and another person asked an hour ago to move L 300.00. So the person sees the request to decide, asks for another one of L 500.00 (which they cannot decide
// themselves: the interface offers no action on it), and approves the one of the other person: the credit falls, the statement of both students gets the line and
// the list shows the charge it paid. Against the SIMULATED API, in the scenario `payments-credit-transfer`; the lock, the concurrency and the rules of the
// database are proven by the backend tests, and the permission gate by the component tests (the simulator signs in one account that can do everything).
const STATEMENT = `/charges/statement?studentId=${studentId(1)}`;
const SIBLING_STATEMENT = `/charges/statement?studentId=${studentId(2)}`;
const POST_REQUEST = (call: { method: string; path: string }) => call.method === "POST" && call.path.endsWith("/credit-transfers");
const POST_APPROVE = (call: { method: string; path: string }) => call.method === "POST" && call.path.endsWith("/approve");
const SAVE = { timeout: 15_000 } as const;

// The page is checked with no dialog open: axe cannot tell the contrast of a text that sits over the overlay of a dialog, and the dialog is checked in the
// component library with its stories in both themes.
async function expectNoBlockingViolations(page: Page): Promise<void> {
  const outcome = await new AxeBuilder({ page }).withTags([...A11Y_TAGS]).analyze();
  expect(partitionViolations(outcome.violations, outcome.incomplete).blocking.map((violation) => violation.id)).toEqual([]);
}

test.describe("transferring the credit of a student to a sibling", () => {
  test("lists the request of another person, requests another one that the person cannot decide, approves the first, and then the credit has fallen, the list shows the charge it paid and both statements carry the line", async ({
    page,
    request,
    scenarioId,
  }) => {
    await applyPreset(page, scenarioId, "payments-credit-transfer");
    await seedSession(page);

    await page.goto(STATEMENT);
    await expect(page.getByRole("heading", { level: 3, name: "Transferencias a hermanos", exact: true })).toBeVisible(SAVE);
    const requests = page.getByRole("table", { name: "Solicitudes de transferencia de saldo a favor" });
    await expect(requests.getByRole("row", { name: /300\.00/ })).toContainText("Pendiente de aprobación", SAVE);
    await expect(page.getByRole("button", { name: /Aprobar la transferencia de E-000001 a E-000002/ })).toBeVisible();
    await expectNoBlockingViolations(page);

    // The request restates the credit and what the sibling owes, with the figures of the server, and nothing is sent until it is confirmed.
    await page.getByRole("button", { name: /Transferir a un hermano el saldo a favor en/ }).click();
    const form = dialog(page);
    await form.getByLabel(/Hermano que recibe/).selectOption({ index: 1 });
    await expect(form.getByText("Lo que debe el hermano", { exact: true })).toBeVisible();
    await form.getByLabel(/Monto a transferir/).fill("500.00");
    await form.getByLabel(/^Motivo/).fill("La familia pidió pagar la colegiatura del hermano con el saldo.");
    expect((await recordedCalls(request, scenarioId)).filter(POST_REQUEST)).toHaveLength(0);
    await form.getByRole("button", { name: "Solicitar transferencia" }).click();

    // Requested once, pending, and with no action on it for the person who asked.
    await expect(page.getByText(/La solicitud de transferencia quedó pendiente de aprobación/)).toBeVisible(SAVE);
    expect((await recordedCalls(request, scenarioId)).filter(POST_REQUEST)).toHaveLength(1);
    await expect(requests.getByRole("row", { name: /500\.00/ })).toContainText("Pendiente de aprobación", SAVE);
    await expect(page.getByRole("button", { name: /Aprobar la transferencia de E-000001 a E-000002/ })).toHaveCount(1);
    await expectNoBlockingViolations(page);

    // The person approves the request of the other one: the credit falls from L 2,000.00 to L 1,700.00 and the list shows the charge that was paid.
    await page.getByRole("button", { name: /Aprobar la transferencia de E-000001 a E-000002/ }).click();
    await expect(dialog(page).getByText("Da el saldo")).toBeVisible();
    expect((await recordedCalls(request, scenarioId)).filter(POST_APPROVE)).toHaveLength(0);
    await dialog(page).getByRole("button", { name: "Aprobar transferencia" }).click();

    await expect(page.getByText(/La transferencia quedó aprobada y aplicada a los cargos del hermano/)).toBeVisible(SAVE);
    expect((await recordedCalls(request, scenarioId)).filter(POST_APPROVE)).toHaveLength(1);
    await expect(requests.getByRole("row", { name: /Aprobada/ })).toContainText("300.00", SAVE);
    await expect(page.getByText(/1,700\.00/).first()).toBeVisible(SAVE);
    await expect(page.getByRole("button", { name: /Aprobar la transferencia/ })).toHaveCount(0);
    await expectNoBlockingViolations(page);

    // The statement of the sibling carries the line of the transfer.
    await page.goto(SIBLING_STATEMENT);
    await expect(page.getByText(/Transferencia de saldo a favor/).first()).toBeVisible(SAVE);
  });
});
