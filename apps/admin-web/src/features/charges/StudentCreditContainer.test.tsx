import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import {
  creditApplication,
  creditApplicationPage,
  creditApplicationRecord,
  currencyCredit,
  problem,
  statementRecord,
  student,
  studentCreditRecord,
  studentStatement,
} from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { renderCharges } from "../../test/render-charges.tsx";

// The credit of a student below the statement, over the real route, the real query layer and the real transport: the credit and its history are read for
// the student of the address, the action exists only for who holds payments:create, the application carries an Idempotency-Key that survives an unknown
// outcome and is renewed after a refusal, everything derived is read again once the server confirms, and each answer of the load has its state (the skeleton
// is the presentation's own test: the reads here answer at once).
installMswServer();

const ANA = student({ id: "00000000-0000-4000-8000-000000005001", firstName: "Ana", lastName: "Aguilar", studentCode: "E-000001" });
const STATEMENT = `/api/v1/charges/students/${ANA.id}/statement`;
const CREDIT = "/api/v1/payments/credit";
const APPLICATIONS = "/api/v1/payments/credit-applications";
const TIMEOUT = { timeout: 10_000 };
const READER = ["charges:read", "payments:read"];
const WRITER = [...READER, "payments:create"];
const sent = (method: string, path: string) => requests().filter((entry) => entry.method === method.toUpperCase() && entry.path === path);

function serve(options: { readonly applications?: ReturnType<typeof creditApplicationPage> } = {}) {
  route("get", STATEMENT, statementRecord(studentStatement({ studentId: ANA.id })));
  route("get", CREDIT, studentCreditRecord([currencyCredit()], ANA.id));
  route("get", APPLICATIONS, options.applications ?? creditApplicationPage([]));
}

async function openDialog(permissions: readonly string[] = WRITER, path = `/charges/statement?studentId=${ANA.id}`) {
  const user = userEvent.setup();
  const view = renderCharges(path, { permissions });
  await user.click(await screen.findByRole("button", { name: /Aplicar saldo a favor en/ }, TIMEOUT));
  return { user, view, dialog: within(await screen.findByRole("dialog", { name: "Aplicar saldo a favor" })) };
}

describe("the credit of a student on the statement", () => {
  it("reads the credit and the history of the student of the address, and shows the figures the server sent", async () => {
    serve({ applications: creditApplicationPage([creditApplication({ amount: { amount: "300.00", currency: "HNL" } })]) });
    renderCharges(`/charges/statement?studentId=${ANA.id}`, { permissions: WRITER });

    expect(await screen.findByText("Saldo a favor disponible", {}, TIMEOUT)).toBeInTheDocument();
    expect(await screen.findByRole("row", { name: /Mensualidad, 2027-02/ }, TIMEOUT)).toBeInTheDocument();
    expect(new URLSearchParams(sent("get", CREDIT)[0]?.search).get("studentId")).toBe(ANA.id);
    const history = new URLSearchParams(sent("get", APPLICATIONS)[0]?.search);
    expect(history.get("studentId")).toBe(ANA.id);
    expect(history.get("page")).toBe("0");
    expect(history.get("size")).toBe("10");
  });

  it("pages the history in the server and keeps the page in the address", async () => {
    const user = userEvent.setup();
    route("get", STATEMENT, statementRecord(studentStatement({ studentId: ANA.id })));
    route("get", CREDIT, studentCreditRecord([currencyCredit()], ANA.id));
    route("get", APPLICATIONS, creditApplicationPage([creditApplication()], { total: 25 }), creditApplicationPage([creditApplication()], { page: 1, total: 25 }));
    const view = renderCharges(`/charges/statement?studentId=${ANA.id}`, { permissions: WRITER });

    const pages = await screen.findByRole("navigation", { name: "Páginas del historial de aplicaciones" }, TIMEOUT);
    await user.click(within(pages).getByRole("button", { name: /Siguiente/ }));

    await waitFor(() => {
      expect(sent("get", APPLICATIONS)).toHaveLength(2);
    }, TIMEOUT);
    expect(new URLSearchParams(sent("get", APPLICATIONS)[1]?.search).get("page")).toBe("1");
    expect(view.router.state.location.searchStr).toContain("creditPage=2");
  });

  it("opens the history at the page of the address, counted from zero for the server", async () => {
    serve({ applications: creditApplicationPage([creditApplication()], { page: 2, total: 25 }) });
    renderCharges(`/charges/statement?studentId=${ANA.id}&creditPage=3`, { permissions: WRITER });

    await screen.findByRole("row", { name: /Mensualidad, 2027-02/ }, TIMEOUT);
    expect(new URLSearchParams(sent("get", APPLICATIONS)[0]?.search).get("page")).toBe("2");
  });

  it("restates the preview in the dialog and applies with the Idempotency-Key, then reads everything derived again and announces the success", async () => {
    route("get", STATEMENT, statementRecord(studentStatement({ studentId: ANA.id })));
    route("get", CREDIT, studentCreditRecord([currencyCredit()], ANA.id), studentCreditRecord([], ANA.id));
    route("get", APPLICATIONS, creditApplicationPage([]), creditApplicationPage([creditApplication()]));
    route("post", APPLICATIONS, creditApplicationRecord(creditApplication()));
    const { user, dialog } = await openDialog();

    expect(dialog.getByText("Monto a aplicar")).toBeInTheDocument();
    expect(within(dialog.getByRole("row", { name: /Mensualidad/ })).getAllByText(/300\.00/).length).toBeGreaterThan(0);
    await user.click(dialog.getByRole("button", { name: "Aplicar saldo a favor" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    }, TIMEOUT);
    const post = sent("post", APPLICATIONS);
    expect(post).toHaveLength(1);
    expect(JSON.parse(post[0]?.body ?? "{}")).toEqual({ studentId: ANA.id, currency: "HNL" });
    expect(post[0]?.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => {
      expect(sent("get", STATEMENT)).toHaveLength(2);
      expect(sent("get", CREDIT)).toHaveLength(2);
      expect(sent("get", APPLICATIONS)).toHaveLength(2);
    }, TIMEOUT);
    expect(await screen.findByText(/El saldo a favor se aplicó a los cargos abiertos más antiguos/, {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Aplicar saldo a favor en/ })).not.toBeInTheDocument();
    expect(await screen.findByText("El estudiante no tiene saldo a favor", {}, TIMEOUT)).toBeInTheDocument();
  });

  it("repeats the same Idempotency-Key after an unknown outcome and renews it after a definite refusal", async () => {
    serve();
    route("post", APPLICATIONS, "network-error", problem("nothing-to-apply", 422, { traceId: "01J8Z4K2QF9P0X" }), creditApplicationRecord(creditApplication()));
    const { user, dialog } = await openDialog();
    const submit = () => user.click(dialog.getByRole("button", { name: "Aplicar saldo a favor" }));

    await submit();
    await waitFor(() => {
      expect(sent("post", APPLICATIONS)).toHaveLength(1);
    }, TIMEOUT);
    await waitFor(() => {
      expect(dialog.getByRole("button", { name: "Aplicar saldo a favor" })).toBeEnabled();
    }, TIMEOUT);
    await submit();
    expect(await dialog.findByText(/No hay saldo a favor que aplicar/, {}, TIMEOUT)).toBeInTheDocument();
    expect(dialog.getByText(/01J8Z4K2QF9P0X/)).toBeInTheDocument();
    await waitFor(() => {
      expect(dialog.getByRole("button", { name: "Aplicar saldo a favor" })).toBeEnabled();
    }, TIMEOUT);
    await submit();

    await waitFor(() => {
      expect(sent("post", APPLICATIONS)).toHaveLength(3);
    }, TIMEOUT);
    const [first, second, third] = sent("post", APPLICATIONS).map((entry) => entry.headers.get("Idempotency-Key"));
    expect(second).toBe(first);
    expect(third).not.toBe(first);
  });

  it("tells a key already used for another request with the text of its code", async () => {
    serve();
    route("post", APPLICATIONS, problem("idempotency-payload-mismatch", 422));
    const { user, dialog } = await openDialog();

    await user.click(dialog.getByRole("button", { name: "Aplicar saldo a favor" }));

    expect(await dialog.findByText(/ya se había usado para otra solicitud distinta/, {}, TIMEOUT)).toBeInTheDocument();
  });

  it("cannot be dismissed while the application is being sent", async () => {
    serve();
    route("post", APPLICATIONS, creditApplicationRecord(creditApplication()));
    const { user, dialog } = await openDialog();

    const submit = user.click(dialog.getByRole("button", { name: "Aplicar saldo a favor" }));
    await waitFor(() => {
      expect(dialog.getByRole("button", { name: "Cancelar" })).toBeDisabled();
    }, TIMEOUT);
    await submit;
  });

  it("draws no action for a person who can read payments but not create them, and sends no write", async () => {
    serve();
    renderCharges(`/charges/statement?studentId=${ANA.id}`, { permissions: READER });

    expect(await screen.findByText("Saldo a favor disponible", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Aplicar saldo a favor/ })).not.toBeInTheDocument();
    expect(sent("post", APPLICATIONS)).toHaveLength(0);
  });

  it("shows nothing of the credit, and asks nothing for it, to a person who cannot read payments", async () => {
    route("get", STATEMENT, statementRecord(studentStatement({ studentId: ANA.id })));
    renderCharges(`/charges/statement?studentId=${ANA.id}`, { permissions: ["charges:read"] });

    await screen.findByRole("row", { name: /Colegiatura/ }, TIMEOUT);
    expect(screen.queryByRole("heading", { name: "Saldo a favor" })).not.toBeInTheDocument();
    expect(sent("get", CREDIT)).toHaveLength(0);
    expect(sent("get", APPLICATIONS)).toHaveLength(0);
  });

  it("says in words that the student has no credit and that nothing has been applied", async () => {
    route("get", STATEMENT, statementRecord(studentStatement({ studentId: ANA.id })));
    route("get", CREDIT, studentCreditRecord([], ANA.id));
    route("get", APPLICATIONS, creditApplicationPage([]));
    renderCharges(`/charges/statement?studentId=${ANA.id}`, { permissions: WRITER });

    expect(await screen.findByText("El estudiante no tiene saldo a favor", {}, TIMEOUT)).toBeInTheDocument();
    expect(await screen.findByText("Todavía no se ha aplicado saldo a favor", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Aplicar saldo a favor/ })).not.toBeInTheDocument();
  });

  it("tells a failed read of the credit and of the history, each with the trace id and a retry that reads again", async () => {
    const user = userEvent.setup();
    route("get", STATEMENT, statementRecord(studentStatement({ studentId: ANA.id })));
    route("get", CREDIT, problem("internal-error", 500, { traceId: "0af7651916cd" }), studentCreditRecord([currencyCredit()], ANA.id));
    route("get", APPLICATIONS, problem("internal-error", 500, { traceId: "1bf7651916cd" }), creditApplicationPage([creditApplication()]));
    renderCharges(`/charges/statement?studentId=${ANA.id}`, { permissions: WRITER });

    expect(await screen.findByText("No se pudo cargar el saldo a favor", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByText(/0af7651916cd/)).toBeInTheDocument();
    expect(await screen.findByText("No se pudo cargar el historial de aplicaciones", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByText(/1bf7651916cd/)).toBeInTheDocument();

    for (const retry of screen.getAllByRole("button", { name: /Reintentar/ })) await user.click(retry);

    expect(await screen.findByText("Saldo a favor disponible", {}, TIMEOUT)).toBeInTheDocument();
    expect(await screen.findByRole("row", { name: /Mensualidad, 2027-02/ }, TIMEOUT)).toBeInTheDocument();
  });

});
