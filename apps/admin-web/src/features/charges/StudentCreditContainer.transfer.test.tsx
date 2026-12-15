import { screen, waitFor, within, type BoundFunctions, type queries } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import {
  creditApplicationPage,
  creditRefundPage,
  creditLine,
  creditSiblings,
  creditTransfer,
  creditTransferPage,
  creditTransferRecord,
  currencyCredit,
  problem,
  statementRecord,
  student,
  studentCreditRecord,
  studentStatement,
} from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { renderCharges } from "../../test/render-charges.tsx";

// The transfer of credit to a sibling below the statement, over the real route, the real query layer and the real transport: the requests of the student are read
// a page at a time in the server and the page is in the address; the action to request exists only for who holds payments:void and only where a sibling owes;
// the request carries an Idempotency-Key that survives an unknown outcome and is renewed after a refusal; Approve and Reject exist only for who holds
// payments:approve and did not make the request; every refusal of the server has its text; and everything derived is read again once the server confirms.
installMswServer();

const ANA = student({ id: "00000000-0000-4000-8000-000000005001", firstName: "Ana", lastName: "Aguilar", studentCode: "E-000001" });
const ME = "00000000-0000-4000-8000-0000000000a1";
const OTHER = "00000000-0000-4000-8000-0000000000c9";
const STATEMENT = `/api/v1/charges/students/${ANA.id}/statement`;
const CREDIT = "/api/v1/payments/credit";
const APPLICATIONS = "/api/v1/payments/credit-applications";
const SIBLINGS = "/api/v1/payments/credit-transfers/siblings";
const TRANSFERS = "/api/v1/payments/credit-transfers";
const REFUNDS = "/api/v1/payments/credit-refunds";
const PENDING = creditTransfer({ requestedBy: OTHER });
const DECIDE = (action: string, id = PENDING.id) => `${TRANSFERS}/${id}/${action}`;
const TIMEOUT = { timeout: 10_000 };
const READER = ["charges:read", "payments:read"];
const REQUESTER = [...READER, "payments:void"];
const DECIDER = [...READER, "payments:approve"];
const REASON = "El hermano tiene una deuda abierta y la familia lo pidió.";
const sent = (method: string, path: string) => requests().filter((entry) => entry.method === method.toUpperCase() && entry.path === path);

function serve(
  options: { readonly transfers?: ReturnType<typeof creditTransferPage>; readonly siblings?: ReturnType<typeof creditSiblings> } = {},
): void {
  route("get", STATEMENT, statementRecord(studentStatement({ studentId: ANA.id })));
  route("get", CREDIT, studentCreditRecord([currencyCredit()], ANA.id));
  route("get", APPLICATIONS, creditApplicationPage([]));
  route("get", SIBLINGS, options.siblings ?? creditSiblings([{}], ANA.id));
  route("get", TRANSFERS, options.transfers ?? creditTransferPage([PENDING]));
  route("get", REFUNDS, creditRefundPage([]));
}

const at = (path = `/charges/statement?studentId=${ANA.id}`): string => path;

async function openRequest(permissions: readonly string[] = REQUESTER) {
  const user = userEvent.setup();
  const view = renderCharges(at(), { permissions, accountId: ME });
  await user.click(await screen.findByRole("button", { name: /Transferir a un hermano el saldo a favor en/ }, TIMEOUT));
  return { user, view, dialog: within(await screen.findByRole("dialog", { name: "Transferir saldo a favor a un hermano" })) };
}

async function fillRequest(user: ReturnType<typeof userEvent.setup>, dialog: BoundFunctions<typeof queries>, values: { sibling?: boolean; amount?: string; reason?: string } = {}) {
  if (values.sibling !== false) await user.selectOptions(dialog.getByLabelText(/Hermano que recibe/), "00000000-0000-4000-8000-000000005002");
  await user.type(dialog.getByLabelText(/Monto a transferir/), values.amount ?? "300.00");
  await user.type(dialog.getByLabelText(/^Motivo/), values.reason ?? REASON);
}

describe("the requests to transfer credit on the statement", () => {
  it("reads the requests of the student of the address a page of ten at a time, and shows what the server sent", async () => {
    serve();
    renderCharges(at(), { permissions: READER, accountId: ME });

    expect(await screen.findByText("De E-000001 a E-000002", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByText("Pendiente de aprobación")).toBeInTheDocument();
    const query = new URLSearchParams(sent("get", TRANSFERS)[0]?.search);
    expect(query.get("studentId")).toBe(ANA.id);
    expect(query.get("page")).toBe("0");
    expect(query.get("size")).toBe("10");
  });

  it("pages in the server and keeps the page in the address", async () => {
    const user = userEvent.setup();
    route("get", STATEMENT, statementRecord(studentStatement({ studentId: ANA.id })));
    route("get", CREDIT, studentCreditRecord([currencyCredit()], ANA.id));
    route("get", APPLICATIONS, creditApplicationPage([]));
    route("get", TRANSFERS, creditTransferPage([PENDING], { total: 25 }), creditTransferPage([PENDING], { page: 1, total: 25 }));
    route("get", REFUNDS, creditRefundPage([]));
    const view = renderCharges(at(), { permissions: READER, accountId: ME });

    const pages = await screen.findByRole("navigation", { name: "Páginas de las transferencias" }, TIMEOUT);
    await user.click(within(pages).getByRole("button", { name: /Siguiente/ }));

    await waitFor(() => {
      expect(sent("get", TRANSFERS)).toHaveLength(2);
    }, TIMEOUT);
    expect(new URLSearchParams(sent("get", TRANSFERS)[1]?.search).get("page")).toBe("1");
    expect(view.router.state.location.searchStr).toContain("transferPage=2");
  });

  it("opens at the page of the address, counted from zero for the server", async () => {
    serve({ transfers: creditTransferPage([PENDING], { page: 2, total: 25 }) });
    renderCharges(at(`/charges/statement?studentId=${ANA.id}&transferPage=3`), { permissions: READER, accountId: ME });

    await screen.findByText("De E-000001 a E-000002", {}, TIMEOUT);
    expect(new URLSearchParams(sent("get", TRANSFERS)[0]?.search).get("page")).toBe("2");
  });

  it("says in words that there are no transfers, and tells a failed read with the trace id and a retry that reads again", async () => {
    const user = userEvent.setup();
    serve({ transfers: creditTransferPage([]) });
    const empty = renderCharges(at(), { permissions: READER, accountId: ME });
    expect(await screen.findByText("Todavía no hay transferencias", {}, TIMEOUT)).toBeInTheDocument();
    empty.unmount();

    route("get", STATEMENT, statementRecord(studentStatement({ studentId: ANA.id })));
    route("get", CREDIT, studentCreditRecord([currencyCredit()], ANA.id));
    route("get", APPLICATIONS, creditApplicationPage([]));
    route("get", TRANSFERS, problem("internal-error", 500, { traceId: "2cf7651916cd" }), creditTransferPage([PENDING]));
    route("get", REFUNDS, creditRefundPage([]));
    renderCharges(at(), { permissions: READER, accountId: ME });

    expect(await screen.findByText("No se pudieron cargar las transferencias", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByText(/2cf7651916cd/)).toBeInTheDocument();
    await user.click(screen.getAllByRole("button", { name: /Reintentar/ }).at(-1) as HTMLElement);
    expect(await screen.findByText("De E-000001 a E-000002", {}, TIMEOUT)).toBeInTheDocument();
  });

  it("shows nothing of the transfers, and asks nothing for them, to a person who cannot read payments", async () => {
    route("get", STATEMENT, statementRecord(studentStatement({ studentId: ANA.id })));
    renderCharges(at(), { permissions: ["charges:read"], accountId: ME });

    await screen.findByRole("row", { name: /Colegiatura/ }, TIMEOUT);
    expect(screen.queryByRole("heading", { name: "Transferencias a hermanos" })).not.toBeInTheDocument();
    expect(sent("get", TRANSFERS)).toHaveLength(0);
    expect(sent("get", SIBLINGS)).toHaveLength(0);
  });
});

describe("the request of a transfer", () => {
  it("draws no action without payments:void, and does not ask for the siblings", async () => {
    serve();
    renderCharges(at(), { permissions: READER, accountId: ME });

    expect(await screen.findByText("Saldo a favor disponible", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Transferir a un hermano/ })).not.toBeInTheDocument();
    expect(sent("get", SIBLINGS)).toHaveLength(0);
  });

  it("says that the siblings could not be read, instead of silently hiding the action, and a retry reads them again", async () => {
    const user = userEvent.setup();
    serve();
    route("get", SIBLINGS, problem("internal-error", 500, { traceId: "7ab31c90e2f4" }), creditSiblings([{}], ANA.id));
    renderCharges(at(), { permissions: REQUESTER, accountId: ME });

    expect(await screen.findByText("No se pudo saber si el estudiante tiene hermanos con deuda", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByText(/7ab31c90e2f4/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Transferir a un hermano/ })).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Reintentar la lectura de los hermanos" }));
    expect(await screen.findByRole("button", { name: /Transferir a un hermano el saldo a favor en/ }, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByText("No se pudo saber si el estudiante tiene hermanos con deuda")).not.toBeInTheDocument();
    expect(sent("get", SIBLINGS)).toHaveLength(2);
  });

  it("draws no action when no sibling owes anything, and when the student has no sibling", async () => {
    serve({ siblings: creditSiblings([{ debts: [] }], ANA.id) });
    const first = renderCharges(at(), { permissions: REQUESTER, accountId: ME });
    expect(await screen.findByText("Saldo a favor disponible", {}, TIMEOUT)).toBeInTheDocument();
    await waitFor(() => {
      expect(sent("get", SIBLINGS)).toHaveLength(1);
    }, TIMEOUT);
    expect(screen.queryByRole("button", { name: /Transferir a un hermano/ })).not.toBeInTheDocument();
    first.unmount();

    serve({ siblings: creditSiblings([], ANA.id) });
    renderCharges(at(), { permissions: REQUESTER, accountId: ME });
    expect(await screen.findByText("Saldo a favor disponible", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Transferir a un hermano/ })).not.toBeInTheDocument();
  });

  it("restates the credit and what the sibling owes, then requests with the Idempotency-Key and reads the requests again, announcing the success", async () => {
    serve();
    route("post", TRANSFERS, creditTransferRecord(creditTransfer({ requestedBy: ME })));
    const { user, dialog } = await openRequest();

    expect(dialog.getByText("Saldo a favor disponible")).toBeInTheDocument();
    await user.selectOptions(dialog.getByLabelText(/Hermano que recibe/), "00000000-0000-4000-8000-000000005002");
    expect(dialog.getByText("Lo que debe el hermano")).toBeInTheDocument();
    expect(dialog.getAllByText(/800\.00/).length).toBeGreaterThan(0);
    await user.type(dialog.getByLabelText(/Monto a transferir/), "300.00");
    await user.type(dialog.getByLabelText(/^Motivo/), `  ${REASON}  `);
    await user.click(dialog.getByRole("button", { name: "Solicitar transferencia" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    }, TIMEOUT);
    const post = sent("post", TRANSFERS);
    expect(post).toHaveLength(1);
    expect(JSON.parse(post[0]?.body ?? "{}")).toEqual({
      fromStudentId: ANA.id,
      toStudentId: "00000000-0000-4000-8000-000000005002",
      amount: { amount: "300.00", currency: "HNL" },
      reason: REASON,
    });
    expect(post[0]?.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => {
      expect(sent("get", TRANSFERS)).toHaveLength(2);
    }, TIMEOUT);
    expect(await screen.findByText(/La solicitud de transferencia quedó pendiente de aprobación/, {}, TIMEOUT)).toBeInTheDocument();
  });

  it("asks nothing of the server while the sibling, the amount or the reason is missing or does not hold", async () => {
    serve();
    const { user, dialog } = await openRequest();

    await user.click(dialog.getByRole("button", { name: "Solicitar transferencia" }));
    expect((await dialog.findAllByText("Este dato es obligatorio.")).length).toBeGreaterThan(0);
    await fillRequest(user, dialog, { sibling: true, amount: "12.345", reason: "corto" });
    await user.click(dialog.getByRole("button", { name: "Solicitar transferencia" }));

    await waitFor(() => {
      expect(dialog.getAllByText(/Escriba|entre 20 y 500|dígitos/).length).toBeGreaterThan(0);
    }, TIMEOUT);
    expect(sent("post", TRANSFERS)).toHaveLength(0);
  });

  it("repeats the same Idempotency-Key after an unknown outcome and renews it after a definite refusal", async () => {
    serve();
    route("post", TRANSFERS, "network-error", problem("transfer-exceeds-available", 422, { traceId: "01J8Z4K2QF9P0X" }), creditTransferRecord(creditTransfer({ requestedBy: ME })));
    const { user, dialog } = await openRequest();
    await fillRequest(user, dialog);
    const submit = () => user.click(dialog.getByRole("button", { name: "Solicitar transferencia" }));

    await submit();
    await waitFor(() => {
      expect(sent("post", TRANSFERS)).toHaveLength(1);
      expect(dialog.getByRole("button", { name: "Solicitar transferencia" })).toBeEnabled();
    }, TIMEOUT);
    await submit();
    expect(await dialog.findByText(/El monto es mayor que el saldo a favor disponible/, {}, TIMEOUT)).toBeInTheDocument();
    expect(dialog.getByText(/01J8Z4K2QF9P0X/)).toBeInTheDocument();
    await waitFor(() => {
      expect(dialog.getByRole("button", { name: "Solicitar transferencia" })).toBeEnabled();
    }, TIMEOUT);
    await submit();

    await waitFor(() => {
      expect(sent("post", TRANSFERS)).toHaveLength(3);
    }, TIMEOUT);
    const [first, second, third] = sent("post", TRANSFERS).map((entry) => entry.headers.get("Idempotency-Key"));
    expect(second).toBe(first);
    expect(third).not.toBe(first);
  });

  it.each([
    ["not-a-sibling", 422, /no comparte un encargado vigente/],
    ["idempotency-payload-mismatch", 422, /ya se había usado para otra solicitud distinta/],
    ["forbidden", 403, /No tiene permiso/],
  ] as const)("tells the refusal %s of the server in the dialog, with its own text", async (code, status, text) => {
    serve();
    route("post", TRANSFERS, problem(code, status));
    const { user, dialog } = await openRequest();
    await fillRequest(user, dialog);

    await user.click(dialog.getByRole("button", { name: "Solicitar transferencia" }));

    expect(await dialog.findByText(text, {}, TIMEOUT)).toBeInTheDocument();
  });

  it("puts the errors of a 400 under the fields they name", async () => {
    serve();
    route("post", TRANSFERS, problem("validation-failed", 400, { errors: [{ field: "amount.amount", reason: "pattern" }] }));
    const { user, dialog } = await openRequest();
    await fillRequest(user, dialog);

    await user.click(dialog.getByRole("button", { name: "Solicitar transferencia" }));

    expect(await dialog.findByRole("link", { name: /Escriba el importe con punto decimal/ }, TIMEOUT)).toHaveAttribute("href", "#credit-transfer-amount");
  });

  it("cannot be dismissed while the request is being sent", async () => {
    serve();
    route("post", TRANSFERS, creditTransferRecord(creditTransfer({ requestedBy: ME })));
    const { user, dialog } = await openRequest();
    await fillRequest(user, dialog);

    const submit = user.click(dialog.getByRole("button", { name: "Solicitar transferencia" }));
    await waitFor(() => {
      expect(dialog.getByRole("button", { name: "Cancelar" })).toBeDisabled();
    }, TIMEOUT);
    await submit;
  });
});

describe("the decision on a request to transfer", () => {
  async function openDecision(name: RegExp, permissions: readonly string[] = DECIDER) {
    const user = userEvent.setup();
    const view = renderCharges(at(), { permissions, accountId: ME });
    await user.click(await screen.findByRole("button", { name }, TIMEOUT));
    return { user, view };
  }
  const approveName = /Aprobar la transferencia de E-000001 a E-000002/;
  const rejectName = /Rechazar la transferencia de E-000001 a E-000002/;

  it("offers Approve and Reject only to who holds payments:approve and did not make the request", async () => {
    serve({ transfers: creditTransferPage([PENDING, creditTransfer({ id: "00000000-0000-4000-8000-000000a00002", requestedBy: ME })]) });
    renderCharges(at(), { permissions: DECIDER, accountId: ME });

    await screen.findAllByText("De E-000001 a E-000002", {}, TIMEOUT);
    expect(screen.getAllByRole("button", { name: approveName })).toHaveLength(1);
    expect(screen.getAllByRole("button", { name: rejectName })).toHaveLength(1);
  });

  it("offers neither without payments:approve", async () => {
    serve();
    renderCharges(at(), { permissions: REQUESTER, accountId: ME });

    await screen.findByText("De E-000001 a E-000002", {}, TIMEOUT);
    expect(screen.queryByRole("button", { name: /Aprobar la transferencia/ })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Rechazar la transferencia/ })).not.toBeInTheDocument();
  });

  it("offers neither on a request already decided or expired", async () => {
    serve({ transfers: creditTransferPage([creditTransfer({ status: "APPROVED", requestedBy: OTHER }), creditTransfer({ id: "00000000-0000-4000-8000-000000a00002", status: "EXPIRED", requestedBy: OTHER })]) });
    renderCharges(at(), { permissions: DECIDER, accountId: ME });

    await screen.findAllByText("De E-000001 a E-000002", {}, TIMEOUT);
    expect(screen.queryByRole("button", { name: /Aprobar la transferencia/ })).not.toBeInTheDocument();
  });

  it("approves with the Idempotency-Key and no body, then reads again everything the ledger changed and announces the success", async () => {
    serve();
    route("post", DECIDE("approve"), creditTransferRecord(creditTransfer({ status: "APPROVED", requestedBy: OTHER, lines: [creditLine()] }), 200));
    const { user } = await openDecision(approveName);

    const dialog = within(await screen.findByRole("dialog", { name: "Aprobar la transferencia" }));
    expect(dialog.getAllByText(/300\.00/).length).toBeGreaterThan(0);
    await user.click(dialog.getByRole("button", { name: "Aprobar transferencia" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    }, TIMEOUT);
    const post = sent("post", DECIDE("approve"));
    expect(post).toHaveLength(1);
    expect(post[0]?.body).toBe("");
    expect(post[0]?.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => {
      expect(sent("get", STATEMENT)).toHaveLength(2);
      expect(sent("get", CREDIT)).toHaveLength(2);
      expect(sent("get", SIBLINGS)).toHaveLength(0);
      expect(sent("get", TRANSFERS)).toHaveLength(2);
    }, TIMEOUT);
    expect(await screen.findByText(/La transferencia quedó aprobada y aplicada a los cargos del hermano/, {}, TIMEOUT)).toBeInTheDocument();
  });

  it("repeats the same Idempotency-Key of an approval after an unknown outcome and renews it after a definite refusal", async () => {
    serve();
    route("post", DECIDE("approve"), "network-error", problem("transfer-exceeds-available", 422), creditTransferRecord(creditTransfer({ status: "APPROVED", requestedBy: OTHER }), 200));
    const { user } = await openDecision(approveName);
    const dialog = within(await screen.findByRole("dialog", { name: "Aprobar la transferencia" }));
    const submit = () => user.click(dialog.getByRole("button", { name: "Aprobar transferencia" }));

    await submit();
    await waitFor(() => {
      expect(sent("post", DECIDE("approve"))).toHaveLength(1);
      expect(dialog.getByRole("button", { name: "Aprobar transferencia" })).toBeEnabled();
    }, TIMEOUT);
    await submit();
    expect(await dialog.findByText(/El monto es mayor que el saldo a favor disponible/, {}, TIMEOUT)).toBeInTheDocument();
    await waitFor(() => {
      expect(dialog.getByRole("button", { name: "Aprobar transferencia" })).toBeEnabled();
    }, TIMEOUT);
    await submit();

    await waitFor(() => {
      expect(sent("post", DECIDE("approve"))).toHaveLength(3);
    }, TIMEOUT);
    const [first, second, third] = sent("post", DECIDE("approve")).map((entry) => entry.headers.get("Idempotency-Key"));
    expect(second).toBe(first);
    expect(third).not.toBe(first);
  });

  it.each([
    ["self-approval-forbidden", 403, /Quien solicitó la transferencia no puede aprobarla ni rechazarla/],
    ["approval-expired", 409, /venció sin que nadie la decidiera/],
    ["credit-transfer-already-decided", 409, /ya había sido aprobada o rechazada/],
    ["transfer-exceeds-available", 422, /El monto es mayor que el saldo a favor disponible/],
    ["not-a-sibling", 422, /no comparte un encargado vigente/],
  ] as const)("tells the refusal %s of an approval in the dialog and reads the screen again when it is stale", async (code, status, text) => {
    serve();
    route("post", DECIDE("approve"), problem(code, status, { traceId: "01J8Z4K2QF9P0X" }));
    const { user } = await openDecision(approveName);
    const dialog = within(await screen.findByRole("dialog", { name: "Aprobar la transferencia" }));

    await user.click(dialog.getByRole("button", { name: "Aprobar transferencia" }));

    expect(await dialog.findByText(text, {}, TIMEOUT)).toBeInTheDocument();
    expect(dialog.getByText(/01J8Z4K2QF9P0X/)).toBeInTheDocument();
    if (code !== "self-approval-forbidden") {
      await waitFor(() => {
        expect(sent("get", TRANSFERS).length).toBeGreaterThan(1);
      }, TIMEOUT);
    }
  });

  it("rejects with the reason, sends it with the Idempotency-Key, and reads only the requests again", async () => {
    serve();
    route("post", DECIDE("reject"), creditTransferRecord(creditTransfer({ status: "REJECTED", requestedBy: OTHER }), 200));
    const { user } = await openDecision(rejectName);
    const dialog = within(await screen.findByRole("dialog", { name: "Rechazar la transferencia" }));

    await user.click(dialog.getByRole("button", { name: "Rechazar transferencia" }));
    expect((await dialog.findAllByText(/Este dato es obligatorio|entre 20 y 500/)).length).toBeGreaterThan(0);
    expect(sent("post", DECIDE("reject"))).toHaveLength(0);
    await user.type(dialog.getByLabelText(/Motivo del rechazo/), `  ${REASON}  `);
    await user.click(dialog.getByRole("button", { name: "Rechazar transferencia" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    }, TIMEOUT);
    const post = sent("post", DECIDE("reject"));
    expect(post).toHaveLength(1);
    expect(JSON.parse(post[0]?.body ?? "{}")).toEqual({ reason: REASON });
    expect(post[0]?.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => {
      expect(sent("get", TRANSFERS)).toHaveLength(2);
    }, TIMEOUT);
    expect(sent("get", STATEMENT)).toHaveLength(1);
    expect(sent("get", CREDIT)).toHaveLength(1);
    expect(await screen.findByText(/La transferencia quedó rechazada/, {}, TIMEOUT)).toBeInTheDocument();
  });

  it("tells the refusal of a rejection in the dialog", async () => {
    serve();
    route("post", DECIDE("reject"), problem("self-approval-forbidden", 403));
    const { user } = await openDecision(rejectName);
    const dialog = within(await screen.findByRole("dialog", { name: "Rechazar la transferencia" }));
    await user.type(dialog.getByLabelText(/Motivo del rechazo/), REASON);

    await user.click(dialog.getByRole("button", { name: "Rechazar transferencia" }));

    expect(await dialog.findByText(/Quien solicitó la transferencia no puede aprobarla ni rechazarla/, {}, TIMEOUT)).toBeInTheDocument();
  });

  it("cannot be dismissed while the decision is being sent", async () => {
    serve();
    route("post", DECIDE("approve"), creditTransferRecord(creditTransfer({ status: "APPROVED", requestedBy: OTHER }), 200));
    const { user } = await openDecision(approveName);
    const dialog = within(await screen.findByRole("dialog", { name: "Aprobar la transferencia" }));

    const submit = user.click(dialog.getByRole("button", { name: "Aprobar transferencia" }));
    await waitFor(() => {
      expect(dialog.getByRole("button", { name: "Cancelar" })).toBeDisabled();
    }, TIMEOUT);
    await submit;
  });
});
