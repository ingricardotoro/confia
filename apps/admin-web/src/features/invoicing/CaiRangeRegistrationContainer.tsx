import { useNavigate, useRouter } from "@tanstack/react-router";
import { toUrlSearch } from "../../shared/resource-screen/list-search.ts";
import { CaiRangeRegistrationView } from "./components/CaiRangeRegistrationView.tsx";
import { CaiRangeFormContainer } from "./CaiRangeFormContainer.tsx";
import { CAI_RANGE_REGISTERED_STATE, caiRangePath, INVOICING_PATHS } from "./invoicing-paths.ts";
import type { CaiRangesSearch } from "./invoicing-search.ts";

export interface CaiRangeRegistrationContainerProps {
  /** The search of the list the person came from: the way back keeps its filter, order and page. */
  readonly search: CaiRangesSearch;
}

/**
 * The registration screen of a CAI range. The form behaves as it always did (validate, send once, map the failure); what this container adds is
 * where the person goes next: back to the list with the filter it had, from the link and from Cancelar, or to the detail of the range the server
 * registered, which says so. The route behind it requires `invoicing:configure`; the server decides again.
 */
export function CaiRangeRegistrationContainer({ search }: CaiRangeRegistrationContainerProps) {
  const navigate = useNavigate();
  const router = useRouter();
  const list = { to: INVOICING_PATHS.caiRanges, search: toUrlSearch(search) as never };
  const toList = () => {
    void navigate(list);
  };

  return (
    <CaiRangeRegistrationView backHref={router.buildLocation(list).href} onBack={toList}>
      <CaiRangeFormContainer
        onRegistered={(range) => {
          // The router types the history state as an interface the app does not extend, so the state is passed as the router takes it.
          void navigate({ to: caiRangePath(range.id), state: CAI_RANGE_REGISTERED_STATE as never });
        }}
        onClose={toList}
      />
    </CaiRangeRegistrationView>
  );
}
