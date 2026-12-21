import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { PERMISSION_CODES } from "../../shared/permissions/permission-codes.ts";
import { CAI_APPROVER, CAI_REGISTRANT, caiRange, caiRangeConsumption, caiRangeRecord, problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { renderFeature } from "../../test/render-feature.tsx";
import { invoicingFeature } from "./feature.tsx";

// One CAI range over the real route, the real query layer and the real transport: what the server says of it (every field and the consumption it computed),
// the activation of a pending range by someone who did not register it, the suspension with its required reason, who is offered which action, each refusal of
// the server in words, and every state of the load. The ranges here are fictitious.
installMswServer();

const ID = "00000000-0000-4000-8000-0000000c0101";
const RANGE = `/api/v1/invoicing/cai-ranges/${ID}`;
const TIMEOUT = { timeout: 10_000 };
const REASON = "Error de captura del último número";
const SOMEONE_ELSE = "00000000-0000-4000-8000-0000000000ff";
const ACTIVATE = "Activar el rango AAAA11-BBBB22";
const SUSPEND = "Suspender el rango AAAA11-BBBB22";
const pending = (override = {}) => caiRange({ id: ID, status: "pending", cai: "AAAA11-BBBB22", registeredBy: CAI_REGISTRANT, ...override });
const active = (override = {}) =>
  caiRange({ id: ID, status: "active", cai: "AAAA11-BBBB22", registeredBy: CAI_REGISTRANT, activatedBy: CAI_APPROVER, activatedAt: "2026-11-02T15:00:00Z", ...override });
const suspended = (override = {}) =>
  caiRange({
    id: ID,
    status: "suspended",
    cai: "AAAA11-BBBB22",
    registeredBy: CAI_REGISTRANT,
    suspendedBy: CAI_APPROVER,
    suspendedAt: "2026-11-03T15:00:00Z",
    suspensionReason: REASON,
    ...override,
  });
const without = (code: string) => PERMISSION_CODES.filter((candidate) => candidate !== code);

const posts = (suffix: string) => requests().filter((sent) => sent.method === "POST" && sent.path === `${RANGE}/${suffix}`);
const gets = () => requests().filter((sent) => sent.method === "GET" && sent.path === RANGE);

interface Open {
  readonly next?: ReturnType<typeof pending>[];
  readonly permissions?: readonly string[];
  readonly accountId?: string;
}

async function open(first = pending(), { next = [], permissions, accountId = CAI_APPROVER }: Open = {}) {
  route("get", RANGE, caiRangeRecord(first), ...next.map((row) => caiRangeRecord(row)));
  const rendered = renderFeature(invoicingFeature, `/invoicing/cai-ranges/${ID}`, { accountId, ...(permissions === undefined ? {} : { permissions }) });
  await screen.findByRole("heading", { level: 2, name: "AAAA11-BBBB22" }, TIMEOUT);
  return rendered;
}

describe("a range opened by its address", () => {
  it("does not say that it was just registered: that is only said to whoever arrives from the registration", async () => {
    await open();

    expect(screen.queryByText(/Se registró el rango/)).not.toBeInTheDocument();
  });
});

describe("the data of a CAI range", () => {
  it("shows every field the server holds and the consumption it computed, with the alert level in text", async () => {
    await open(
      active({
        documentType: "debit_note",
        establishmentCode: "007",
        emissionPointCode: "008",
        rangeFrom: 1,
        rangeTo: 1000,
        currentNumber: 950,
        authorizedOn: "2026-11-01",
        issuanceDeadline: "2027-07-01",
        consumption: caiRangeConsumption({ total: 1000, consumed: 950, remaining: 50, percentConsumed: "95.00", daysRemaining: 12, consumptionLevel: "critical", deadlineLevel: "warning", alertLevel: "critical" }),
      }),
    );

    const summary = within(screen.getByLabelText("Datos del rango"));
    expect(summary.getByText("Nota de débito")).toBeInTheDocument();
    expect(summary.getByText("007")).toBeInTheDocument();
    expect(summary.getByText("008")).toBeInTheDocument();
    expect(summary.getByText("1 a 1,000")).toBeInTheDocument();
    expect(summary.getByText("950")).toBeInTheDocument();
    expect(summary.getByText("1 nov 2026")).toBeInTheDocument();
    expect(summary.getByText("1 jul 2027")).toBeInTheDocument();
    expect(summary.getByText(CAI_REGISTRANT)).toBeInTheDocument();
    expect(summary.getByText(CAI_APPROVER)).toBeInTheDocument();
    expect(summary.getByText("Activo")).toBeInTheDocument();
    const consumption = within(screen.getByLabelText("Consumo del rango", { selector: "dl" }));
    expect(consumption.getByText("1,000")).toBeInTheDocument();
    expect(consumption.getByText("50")).toBeInTheDocument();
    expect(consumption.getByText("95.00 % consumido")).toBeInTheDocument();
    expect(consumption.getByText("12 días")).toBeInTheDocument();
    expect(within(consumption.getByText("Nivel de alerta").parentElement as HTMLElement).getByText("Crítica")).toBeInTheDocument();
    expect(within(consumption.getByText("Alerta por fecha límite").parentElement as HTMLElement).getByText("Advertencia")).toBeInTheDocument();
    expect(screen.getAllByRole("progressbar", { name: "Consumo del rango AAAA11-BBBB22" })[0]).toHaveAttribute("value", "95");
  });

  it("says in a note that a pending range cannot be used yet", async () => {
    await open(pending());
    expect(screen.getByText(/Este rango está pendiente: todavía no se puede usar/)).toBeInTheDocument();
  });

  it("shows the reason of a suspended range and says it cannot be reactivated nor its numbers registered again", async () => {
    await open(suspended());

    expect(within(screen.getByLabelText("Datos del rango")).getByText(REASON)).toBeInTheDocument();
    expect(screen.getByText(/Este rango está suspendido y no se puede reactivar/)).toBeInTheDocument();
    expect(screen.getByText(/Sus números no se pueden volver a registrar/)).toBeInTheDocument();
    expect(screen.queryByText(/regístrelo de nuevo/)).not.toBeInTheDocument();
  });

  it("shows the loading state with the shape of the page", async () => {
    route("get", RANGE, caiRangeRecord(pending()));
    renderFeature(invoicingFeature, `/invoicing/cai-ranges/${ID}`);

    expect(await screen.findByRole("region", { name: "Rangos CAI" }, TIMEOUT)).toHaveAttribute("aria-busy", "true");
  });

  it("shows the error state with the trace id and loads the range on retry", async () => {
    const user = userEvent.setup();
    route("get", RANGE, problem("internal-error", 500, { traceId: "trace-7" }), caiRangeRecord(pending()));
    renderFeature(invoicingFeature, `/invoicing/cai-ranges/${ID}`);

    expect(await screen.findByText("No se pudo cargar el rango CAI", undefined, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByText(/Identificador para soporte: trace-7/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(await screen.findByRole("heading", { level: 2, name: "AAAA11-BBBB22" })).toBeInTheDocument();
  });

  it("tells a range that is not in this institution, as the server answers it", async () => {
    route("get", RANGE, problem("resource-not-found", 404));
    renderFeature(invoicingFeature, `/invoicing/cai-ranges/${ID}`);

    expect(await screen.findByText("No se pudo cargar el rango CAI", undefined, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByText(/El registro ya no existe o no está disponible/)).toBeInTheDocument();
  });
});

describe("who is offered which action", () => {
  it("offers Activar and Suspender on a pending range to an approver who did not register it", async () => {
    await open(pending());

    expect(screen.getByRole("button", { name: ACTIVATE })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: SUSPEND })).toBeInTheDocument();
  });

  it("never offers Activar to the account that registered the range, and still offers Suspender", async () => {
    await open(pending(), { accountId: CAI_REGISTRANT });

    expect(screen.queryByRole("button", { name: ACTIVATE })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: SUSPEND })).toBeInTheDocument();
  });

  it("offers Suspender but not Activar without invoicing:approve-configuration, as to an Administrator or an accountant", async () => {
    await open(pending(), { permissions: without("invoicing:approve-configuration") });

    expect(screen.queryByRole("button", { name: ACTIVATE })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: SUSPEND })).toBeInTheDocument();
  });

  it("offers Activar but not Suspender without invoicing:approve", async () => {
    await open(pending(), { permissions: without("invoicing:approve") });

    expect(screen.getByRole("button", { name: ACTIVATE })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: SUSPEND })).not.toBeInTheDocument();
  });

  it("offers neither action to a session that can only read", async () => {
    await open(pending(), { permissions: ["invoicing:read"] });

    expect(screen.queryByRole("button", { name: ACTIVATE })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: SUSPEND })).not.toBeInTheDocument();
  });

  it("offers only Suspender on an active range", async () => {
    await open(active());

    expect(screen.queryByRole("button", { name: ACTIVATE })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: SUSPEND })).toBeInTheDocument();
  });

  it.each(["exhausted", "expired", "suspended"] as const)("offers no action on a %s range", async (status) => {
    await open(caiRange({ id: ID, cai: "AAAA11-BBBB22", status }));

    expect(screen.queryByRole("button", { name: ACTIVATE })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: SUSPEND })).not.toBeInTheDocument();
  });
});

describe("activating a range", () => {
  it("asks first, sends one request with no body and no Idempotency-Key, reads the range again, and tells it was activated", async () => {
    const user = userEvent.setup();
    await open(pending(), { next: [active()] });
    route("post", `${RANGE}/activation`, caiRangeRecord(active()));

    await user.click(screen.getByRole("button", { name: ACTIVATE }));
    const dialog = await screen.findByRole("dialog", { name: "Activar el rango CAI" });
    expect(within(dialog).getByText("AAAA11-BBBB22")).toBeInTheDocument();
    expect(posts("activation")).toHaveLength(0);
    await user.click(within(dialog).getByRole("button", { name: "Activar rango" }));

    expect(await screen.findByText("Se activó el rango «AAAA11-BBBB22».", undefined, TIMEOUT)).toBeInTheDocument();
    expect(posts("activation")).toHaveLength(1);
    expect(posts("activation")[0]?.body).toBe("");
    expect(posts("activation")[0]?.headers.has("Idempotency-Key")).toBe(false);
    expect(gets().length).toBeGreaterThanOrEqual(2);
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(within(screen.getByLabelText("Datos del rango")).getByText("Activo")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: ACTIVATE })).not.toBeInTheDocument();
  });

  it("sends once while the answer is on its way", async () => {
    const user = userEvent.setup();
    await open(pending(), { next: [active()] });
    route("post", `${RANGE}/activation`, caiRangeRecord(active()));
    await user.click(screen.getByRole("button", { name: ACTIVATE }));
    const dialog = await screen.findByRole("dialog", { name: "Activar el rango CAI" });

    await user.dblClick(within(dialog).getByRole("button", { name: "Activar rango" }));

    await screen.findByText("Se activó el rango «AAAA11-BBBB22».", undefined, TIMEOUT);
    expect(posts("activation")).toHaveLength(1);
  });

  it("tells, in the dialog, that the person who registered the range cannot activate it, when the server refuses with 403", async () => {
    const user = userEvent.setup();
    await open(pending(), { accountId: SOMEONE_ELSE });
    route("post", `${RANGE}/activation`, problem("self-approval-forbidden", 403, { traceId: "trace-3" }));
    await user.click(screen.getByRole("button", { name: ACTIVATE }));
    const dialog = await screen.findByRole("dialog", { name: "Activar el rango CAI" });

    await user.click(within(dialog).getByRole("button", { name: "Activar rango" }));

    const alert = await within(dialog).findByRole("alert");
    expect(alert).toHaveTextContent("Quien registró el rango no puede activarlo");
    expect(alert).toHaveTextContent("Identificador para soporte: trace-3");
    expect(screen.getByRole("dialog", { name: "Activar el rango CAI" })).toBeInTheDocument();
  });

  it.each([
    ["cai-range-active-exists", /Ya hay otro rango activo para el mismo establecimiento/],
    ["cai-range-expired", /La fecha límite de emisión de este rango ya pasó/],
    ["invalid-cai-range-state", /El rango ya no está en un estado que admita este cambio/],
  ] as const)("tells %s in the dialog, and reads the range again because the screen was out of date", async (code, message) => {
    const user = userEvent.setup();
    await open(pending(), { next: [pending()] });
    route("post", `${RANGE}/activation`, problem(code, 409));
    await user.click(screen.getByRole("button", { name: ACTIVATE }));
    const dialog = await screen.findByRole("dialog", { name: "Activar el rango CAI" });

    await user.click(within(dialog).getByRole("button", { name: "Activar rango" }));

    expect(await within(dialog).findByRole("alert")).toHaveTextContent(message);
    await waitFor(() => {
      expect(gets().length).toBeGreaterThanOrEqual(2);
    });
  });

  it("tells a 403 as no permission", async () => {
    const user = userEvent.setup();
    await open();
    route("post", `${RANGE}/activation`, problem("forbidden", 403));
    await user.click(screen.getByRole("button", { name: ACTIVATE }));
    const dialog = await screen.findByRole("dialog", { name: "Activar el rango CAI" });

    await user.click(within(dialog).getByRole("button", { name: "Activar rango" }));

    expect(await within(dialog).findByRole("alert")).toHaveTextContent("No tiene permiso para realizar esta acción.");
  });

  it("changes nothing when the person cancels", async () => {
    const user = userEvent.setup();
    await open();
    await user.click(screen.getByRole("button", { name: ACTIVATE }));
    const dialog = await screen.findByRole("dialog", { name: "Activar el rango CAI" });

    await user.click(within(dialog).getByRole("button", { name: "Cancelar" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });
    expect(posts("activation")).toHaveLength(0);
  });
});

describe("suspending a range", () => {
  async function openSuspension(first = pending(), next: ReturnType<typeof pending>[] = []) {
    const user = userEvent.setup();
    await open(first, { next });
    await user.click(screen.getByRole("button", { name: SUSPEND }));
    const dialog = await screen.findByRole("dialog", { name: "Suspender el rango CAI" });
    return { user, dialog };
  }

  it("requires a reason before sending, and a blank one does not count", async () => {
    const { user, dialog } = await openSuspension();

    await user.click(within(dialog).getByRole("button", { name: "Suspender rango" }));
    await waitFor(() => {
      expect(within(dialog).getByLabelText(/^Motivo de la suspensión/)).toBeInvalid();
    });
    await user.type(within(dialog).getByLabelText(/^Motivo de la suspensión/), "   ");
    await user.click(within(dialog).getByRole("button", { name: "Suspender rango" }));

    expect(within(dialog).getByLabelText(/^Motivo de la suspensión/)).toHaveAccessibleDescription(/Este dato es obligatorio/);
    expect(posts("suspension")).toHaveLength(0);
  });

  it("stops the reason at 500 characters", async () => {
    const { user, dialog } = await openSuspension();

    await user.click(within(dialog).getByLabelText(/^Motivo de la suspensión/));
    await user.paste("m".repeat(520));

    expect(within(dialog).getByLabelText(/^Motivo de la suspensión/)).toHaveValue("m".repeat(500));
    expect(within(dialog).getByLabelText(/^Motivo de la suspensión/)).toHaveAttribute("maxlength", "500");
  });

  it("sends the trimmed reason once, reads the range again, and tells it was suspended with its reason", async () => {
    const { user, dialog } = await openSuspension(active(), [suspended()]);
    route("post", `${RANGE}/suspension`, caiRangeRecord(suspended()));

    await user.type(within(dialog).getByLabelText(/^Motivo de la suspensión/), `  ${REASON}  `);
    await user.click(within(dialog).getByRole("button", { name: "Suspender rango" }));

    expect(await screen.findByText("Se suspendió el rango «AAAA11-BBBB22».", undefined, TIMEOUT)).toBeInTheDocument();
    expect(posts("suspension")).toHaveLength(1);
    expect(JSON.parse(posts("suspension")[0]?.body ?? "{}")).toEqual({ reason: REASON });
    expect(posts("suspension")[0]?.headers.has("Idempotency-Key")).toBe(false);
    expect(within(screen.getByLabelText("Datos del rango")).getByText(REASON)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: SUSPEND })).not.toBeInTheDocument();
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("tells a state the range is no longer in, in the dialog", async () => {
    const { user, dialog } = await openSuspension(active(), [suspended()]);
    route("post", `${RANGE}/suspension`, problem("invalid-cai-range-state", 409));

    await user.type(within(dialog).getByLabelText(/^Motivo de la suspensión/), REASON);
    await user.click(within(dialog).getByRole("button", { name: "Suspender rango" }));

    expect(await within(dialog).findByRole("alert")).toHaveTextContent(/El rango ya no está en un estado que admita este cambio/);
    expect(within(dialog).getByLabelText(/^Motivo de la suspensión/)).toHaveValue(REASON);
  });

  it("tells the field error of a 400 under the reason", async () => {
    const { user, dialog } = await openSuspension();
    route("post", `${RANGE}/suspension`, problem("validation-failed", 400, { errors: [{ field: "reason", reason: "pattern" }] }));

    await user.type(within(dialog).getByLabelText(/^Motivo de la suspensión/), REASON);
    await user.click(within(dialog).getByRole("button", { name: "Suspender rango" }));

    await waitFor(() => {
      expect(within(dialog).getByLabelText(/^Motivo de la suspensión/)).toHaveAccessibleDescription(/Este dato no es válido/);
    });
  });

  it("tells a 403 as no permission", async () => {
    const { user, dialog } = await openSuspension();
    route("post", `${RANGE}/suspension`, problem("forbidden", 403));

    await user.type(within(dialog).getByLabelText(/^Motivo de la suspensión/), REASON);
    await user.click(within(dialog).getByRole("button", { name: "Suspender rango" }));

    expect(await within(dialog).findByRole("alert")).toHaveTextContent("No tiene permiso para realizar esta acción.");
  });
});
