import AxeBuilder from "@axe-core/playwright";
import type { Page } from "@playwright/test";
import { A11Y_TAGS, partitionViolations } from "@confia/config/a11y";
import { studentId } from "../../mock-api/students-seed.ts";
import { applyPreset, dialog, test } from "../../support/charges.ts";
import { clickNavigationLink } from "../../support/navigation.ts";
import { expect, recordedCalls, seedSession } from "../../support/scenario.ts";

// The adjustment in favor of the student with four eyes, from the charges of a student to what is owed on the charge: the action on a charge in force with
// something outstanding, the form (an amount up to what is outstanding and a reason of 20 to 500 characters), the refusal of what does not hold with
// nothing sent, the pending request, what is owed on the charge that does not change, the requester who is not offered the decision, and the request of
// another account, approved from the inbox: the charge then shows the adjusted amount, L 100.00 off L 1,500.00 leaves L 1,400.00, and the statement has its
// line. Against the SIMULATED API, in the scenario of the acceptance criterion: student 1 has a charge of L 1,500.00 and the inbox holds a request of
// L 100.00 that another account made (the session of the simulator is one fixed account, so "another administrator" is that request).
const STUDENT = studentId(1);
const POST_REQUEST = (call: { method: string; path: string }) => call.method === "POST" && call.path.endsWith("/adjustment-requests");
const POST_APPROVE = (call: { method: string; path: string }) => call.method === "POST" && call.path.endsWith("/approve");
const CHARGE_ROW = /Matrícula anual/;
const OPEN_FORM = { name: "Solicitar ajuste del cargo Matrícula anual de 2026-12" };

// The pages are checked with no dialog open: the dialogs of the app are checked in the component library, and axe cannot tell the contrast of a text that sits over the overlay of a dialog.
async function expectNoBlockingViolations(page: Page): Promise<void> {
  const outcome = await new AxeBuilder({ page }).withTags([...A11Y_TAGS]).analyze();
  expect(partitionViolations(outcome.violations, outcome.incomplete).blocking.map((violation) => violation.id)).toEqual([]);
}

test.describe("an adjustment with approval by another person", () => {
  test("requests an adjustment, sees what is owed unchanged and no way to approve it, and approves the request of another person: L 100.00 off L 1,500.00 leaves L 1,400.00", async ({
    page,
    request,
    scenarioId,
  }) => {
    await applyPreset(page, scenarioId, "adjustments-acceptance");
    await seedSession(page);
    await page.goto(`/charges/student-charges?studentId=${STUDENT}`);
    const rows = page.getByRole("table", { name: "Cargos del estudiante" }).getByRole("row");
    await expect(rows).toHaveCount(5);
    await expect(rows.filter({ hasText: CHARGE_ROW })).toContainText("1,500.00 lempiras hondureños");

    // The form names the charge and what is outstanding; an amount above it, and a zero, are refused with nothing sent.
    await page.getByRole("button", OPEN_FORM).click();
    await expect(dialog(page).getByText("Cargo: Matrícula anual, 2026-12")).toBeVisible();
    await dialog(page).getByLabel(/^Monto del ajuste/).fill("1500.01");
    await dialog(page).getByLabel(/^Motivo/).fill("Se cobró de más por un error de captura en la caja");
    await dialog(page).getByRole("button", { name: "Enviar solicitud" }).click();
    await expect(dialog(page).getByText("El monto no puede ser mayor que lo que aún se debe del cargo.").first()).toBeVisible();
    await dialog(page).getByLabel(/^Monto del ajuste/).fill("0");
    await dialog(page).getByRole("button", { name: "Enviar solicitud" }).click();
    await expect(dialog(page).getByText("El importe debe ser mayor que cero.").first()).toBeVisible();
    expect((await recordedCalls(request, scenarioId)).filter(POST_REQUEST)).toHaveLength(0);

    await dialog(page).getByLabel(/^Monto del ajuste/).fill("50.00");
    await dialog(page).getByRole("button", { name: "Enviar solicitud" }).click();

    // The pending request; what is owed on the charge did not change.
    await expect(dialog(page).getByRole("heading", { name: "Solicitud enviada" })).toBeVisible();
    await expect(dialog(page).getByText("50.00 lempiras hondureños", { exact: true })).toBeVisible();
    expect((await recordedCalls(request, scenarioId)).filter(POST_REQUEST)).toHaveLength(1);
    await dialog(page).getByRole("button", { name: "Listo" }).click();
    await expect(dialog(page)).toBeHidden();
    await expect(page.getByRole("button", OPEN_FORM)).toBeFocused();
    await expect(rows.filter({ hasText: CHARGE_ROW })).toContainText("1,500.00 lempiras hondureños");

    // The same account is not offered the decision.
    await clickNavigationLink(page, "Ajustes");
    await expect(page.getByRole("heading", { level: 2, name: "Solicitudes de ajuste" })).toBeVisible();
    const inbox = page.getByRole("table", { name: "Solicitudes de ajuste" }).getByRole("row");
    await expect(inbox).toHaveCount(3);
    await expectNoBlockingViolations(page);
    await inbox.filter({ hasText: "50.00 lempiras hondureños" }).getByRole("link").click();
    await expect(page.getByText(/Usted hizo esta solicitud/)).toBeVisible();
    await expectNoBlockingViolations(page);
    await expect(page.getByRole("button", { name: "Aprobar" })).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Rechazar" })).toHaveCount(0);

    // The request of another account: the inbox filters pending ones, and the detail offers the decision.
    await page.getByRole("link", { name: "Solicitudes de ajuste" }).first().click();
    await page.getByRole("combobox", { name: "Estado" }).selectOption({ label: "Pendiente de aprobación" });
    await expect(page).toHaveURL(/status=PENDING/);
    await expect(inbox).toHaveCount(3);
    await inbox.filter({ hasText: "100.00 lempiras hondureños" }).getByRole("link").click();
    await expect(page.getByRole("button", { name: "Aprobar" })).toBeVisible();
    await page.getByRole("button", { name: "Aprobar" }).click();
    await expect(dialog(page).getByText(/lo que se debe del cargo baja por el monto del ajuste/)).toBeVisible();
    await dialog(page).getByRole("button", { name: "Aprobar ajuste" }).click();

    await expect(page.getByText(/Se aprobó el ajuste/)).toBeVisible();
    await expect(page.getByRole("button", { name: "Aprobar" })).toHaveCount(0);
    await expectNoBlockingViolations(page);
    expect((await recordedCalls(request, scenarioId)).filter(POST_APPROVE)).toHaveLength(1);

    // The charge shows the adjusted amount and L 1,400.00 outstanding.
    await page.getByRole("button", { name: "Ver cargos del estudiante" }).click();
    await expect(page).toHaveURL(/\/charges\/student-charges\?studentId=/);
    const charge = rows.filter({ hasText: CHARGE_ROW });
    await expect(charge).toContainText("100.00 lempiras hondureños");
    await expect(charge).toContainText("1,400.00 lempiras hondureños");

    // The statement of the student has the line of the adjustment.
    await page.getByRole("button", { name: "Ver estado de cuenta" }).click();
    await expect(page).toHaveURL(/\/charges\/statement\?studentId=/);
    const lines = page.getByRole("row").filter({ hasText: "Ajuste" });
    await expect(lines).toHaveCount(1);
    await expect(lines).toContainText("100.00");
  });

  test("tells the person that there are no requests when the inbox is empty", async ({ page, scenarioId }) => {
    await applyPreset(page, scenarioId, "adjustments-empty");
    await seedSession(page);
    await page.goto("/charges/adjustments");
    await expect(page.getByText("No hay solicitudes de ajuste")).toBeVisible();
    await expectNoBlockingViolations(page);
  });

  test("tells the person that the requests could not be loaded, and loads them when they retry", async ({ page, scenarioId }) => {
    await applyPreset(page, scenarioId, "adjustments-server-error");
    await seedSession(page);
    await page.goto("/charges/adjustments");
    await expect(page.getByText("No se pudieron cargar las solicitudes")).toBeVisible({ timeout: 30_000 });

    await page.getByRole("button", { name: "Reintentar" }).click();

    await expect(page.getByRole("table", { name: "Solicitudes de ajuste" }).getByRole("row")).toHaveCount(4);
  });
});
