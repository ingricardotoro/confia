import { screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { caiRangeConsumption } from "../../../test/contract-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { ConsumptionBar } from "./ConsumptionBar.tsx";

// States. AW57, AW58: the consumption bar rendered with props alone. Loading, empty and error do not apply: it is drawn from a consumption that already
// arrived; success is an unused range, a partly used one and a full one.
// The bar shows what the server computed: the percentage as the text it sent, never rounded or recomputed from the counts in the browser.
describe("ConsumptionBar", () => {
  it("is a progress bar with a name and a value text, and writes the percentage the server sent", () => {
    renderWithAdminI18n(<ConsumptionBar cai="AAAA11-BBBB22" consumption={caiRangeConsumption({ total: 1000, consumed: 700, remaining: 300, percentConsumed: "70.00" })} />);

    const bar = screen.getByRole("progressbar", { name: "Consumo del rango AAAA11-BBBB22" });
    expect(bar).toHaveAttribute("value", "70");
    expect(bar).toHaveAttribute("aria-valuetext", "70.00 % consumido: 700 de 1,000 números");
    expect(screen.getByText("70.00 % consumido")).toBeInTheDocument();
  });

  it("does not round a percentage that is just below a threshold, and does not derive it from the counts", () => {
    // 699 of 1000 is 69.90 %, but the server says 69.99: what is shown is what was sent.
    renderWithAdminI18n(<ConsumptionBar cai="X" consumption={caiRangeConsumption({ total: 1000, consumed: 699, remaining: 301, percentConsumed: "69.99" })} />);

    expect(screen.getByText("69.99 % consumido")).toBeInTheDocument();
    expect(screen.getByRole("progressbar")).toHaveAttribute("value", "69.99");
  });

  it("shows an empty bar for an unused range and a full one for an exhausted range", () => {
    const { unmount } = renderWithAdminI18n(<ConsumptionBar cai="X" consumption={caiRangeConsumption({ consumed: 0, percentConsumed: "0.00" })} />);
    expect(screen.getByRole("progressbar")).toHaveAttribute("value", "0");
    unmount();

    renderWithAdminI18n(<ConsumptionBar cai="X" consumption={caiRangeConsumption({ consumed: 1000, remaining: 0, percentConsumed: "100.00", alertLevel: "critical" })} />);
    expect(screen.getByRole("progressbar")).toHaveAttribute("value", "100");
  });
});
