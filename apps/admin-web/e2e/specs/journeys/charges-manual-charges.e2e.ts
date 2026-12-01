import AxeBuilder from "@axe-core/playwright";
import type { Page } from "@playwright/test";
import { A11Y_TAGS, partitionViolations } from "@confia/config/a11y";
import { studentId } from "../../mock-api/students-seed.ts";
import { applyPreset, dialog, test } from "../../support/charges.ts";
import { clickNavigationLink } from "../../support/navigation.ts";
import { expect, recordedCalls, seedSession } from "../../support/scenario.ts";

// The manual charge with four eyes, from the charges of a student to the charge in their list: the action from the charges of the student, the form
// (concept, month, amount, due date and a reason of 20 to 500 characters), the refusal of what does not hold with nothing sent, the pending request with
// the tax and the total the server computed, the account of the student that does not change, the requester who is not offered the decision, and another
// account's request, approved from the inbox, that appears as a MANUAL charge. Against the SIMULATED API, whose student 1 has three charges and whose
// inbox holds a request that another account made (the session of the simulator is one fixed account, so "another administrator" is that request).
const STUDENT = studentId(1);
const POST_REQUEST = (call: { method: string; path: string }) => call.method === "POST" && call.path.endsWith("/manual-charge-requests");
const POST_APPROVE = (call: { method: string; path: string }) => call.method === "POST" && call.path.endsWith("/approve");

// The pages are checked with no dialog open: the dialogs of the app are checked in the component library, and axe cannot tell the contrast of a text that sits over the overlay of a dialog.
async function expectNoBlockingViolations(page: Page): Promise<void> {
  const outcome = await new AxeBuilder({ page }).withTags([...A11Y_TAGS]).analyze();
  expect(partitionViolations(outcome.violations, outcome.incomplete).blocking.map((violation) => violation.id)).toEqual([]);
}

test.describe("a manual charge with approval by another person", () => {
  test("requests a charge, sees the account unchanged and no way to approve it, and approves the request of another person", async ({ page, request, scenarioId }) => {
    await seedSession(page);
    await page.goto(`/charges/student-charges?studentId=${STUDENT}`);
    const rows = page.getByRole("table", { name: "Cargos del estudiante" }).getByRole("row");
    await expect(rows).toHaveCount(4);

    // The request: a short reason is refused and nothing is sent.
    await page.getByRole("button", { name: "Solicitar cargo manual" }).click();
    await dialog(page).getByLabel(/^Concepto/).selectOption({ label: "Libros y útiles" });
    await dialog(page).getByLabel(/^Monto base/).fill("500.00");
    await dialog(page).getByLabel(/^Mes del cargo/).fill("2026-12-01");
    await dialog(page).getByLabel(/^Vence/).fill("2026-12-10");
    await dialog(page).getByLabel(/^Motivo/).fill("corto");
    await dialog(page).getByRole("button", { name: "Enviar solicitud" }).click();
    await expect(dialog(page).getByText("Escriba de 20 a 500 caracteres.").first()).toBeVisible();
    expect((await recordedCalls(request, scenarioId)).filter(POST_REQUEST)).toHaveLength(0);

    await dialog(page).getByLabel(/^Motivo/).fill("El estudiante perdió su carné y necesita uno nuevo");
    await dialog(page).getByRole("button", { name: "Enviar solicitud" }).click();

    // The pending request, with the tax and the total as the server computed them; the account of the student did not change.
    await expect(dialog(page).getByRole("heading", { name: "Solicitud enviada" })).toBeVisible();
    await expect(dialog(page).getByText("500.00 lempiras hondureños", { exact: true })).toBeVisible();
    await expect(dialog(page).getByText("75.00 lempiras hondureños", { exact: true })).toBeVisible();
    await expect(dialog(page).getByText("575.00 lempiras hondureños", { exact: true })).toBeVisible();
    expect((await recordedCalls(request, scenarioId)).filter(POST_REQUEST)).toHaveLength(1);
    await dialog(page).getByRole("button", { name: "Listo" }).click();
    await expect(dialog(page)).toBeHidden();
    await expect(page.getByRole("button", { name: "Solicitar cargo manual" })).toBeFocused();
    await expect(rows).toHaveCount(4);

    // The same account is not offered the decision.
    await clickNavigationLink(page, "Cargos manuales");
    await expect(page.getByRole("heading", { level: 2, name: "Solicitudes de cargos manuales" })).toBeVisible();
    const inbox = page.getByRole("table", { name: "Solicitudes de cargos manuales" }).getByRole("row");
    await expect(inbox).toHaveCount(5);
    await expectNoBlockingViolations(page);
    await inbox.filter({ hasText: "Libros y útiles" }).getByRole("link").click();
    await expect(page.getByText(/Usted hizo esta solicitud/)).toBeVisible();
    await expectNoBlockingViolations(page);
    await expect(page.getByRole("button", { name: "Aprobar" })).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Rechazar" })).toHaveCount(0);

    // The request of another account: the inbox filters pending ones, and the detail offers the decision.
    await page.getByRole("link", { name: "Solicitudes de cargos manuales" }).first().click();
    await page.getByRole("combobox", { name: "Estado" }).selectOption({ label: "Pendiente de aprobación" });
    await expect(page).toHaveURL(/status=PENDING/);
    await expect(inbox).toHaveCount(3);
    await inbox.filter({ hasText: "Multa por retraso" }).getByRole("link").click();
    await page.getByRole("button", { name: "Aprobar" }).click();
    await expect(dialog(page).getByText(/el cargo se crea en la cuenta del estudiante/)).toBeVisible();
    await dialog(page).getByRole("button", { name: "Aprobar cargo" }).click();

    await expect(page.getByText(/Se aprobó la solicitud/)).toBeVisible();
    await expect(page.getByRole("button", { name: "Aprobar" })).toHaveCount(0);
    expect((await recordedCalls(request, scenarioId)).filter(POST_APPROVE)).toHaveLength(1);

    // The charge is in the list of the student.
    await page.getByRole("button", { name: "Ver cargos del estudiante" }).click();
    await expect(page).toHaveURL(/\/charges\/student-charges\?studentId=/);
    await expect(rows).toHaveCount(5);
    await expect(rows.filter({ hasText: "Multa por retraso" })).toHaveCount(1);
  });

  test("tells the person that there are no requests when the inbox is empty", async ({ page, scenarioId }) => {
    await applyPreset(page, scenarioId, "manual-charges-empty");
    await seedSession(page);
    await page.goto("/charges/manual-charges");
    await expect(page.getByText("No hay solicitudes de cargos manuales")).toBeVisible();
  });
});
