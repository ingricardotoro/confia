import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { useAuthorizedSend } from "../../shared/api/authorized-send.tsx";
import { getSequenceContinuity, listSequenceContinuity, type SequenceContinuityListParams } from "../../shared/api/sequence-continuity-operations.ts";
import type { PageParams } from "../../shared/api/resource-client.ts";
import { continuityKeys } from "./reporting-keys.ts";

/** One page of ranges with their continuity figures, as the server pages, filters and orders it. A read, never optimistic. The page on screen stays until the next arrives. */
export function useSequenceContinuityList(params: SequenceContinuityListParams) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: continuityKeys.list(params),
    queryFn: () => send((token) => listSequenceContinuity(token, params)),
    placeholderData: keepPreviousData,
  });
}

/** One range with its intervals and one server page of its voided numbers. The figures on screen stay while the next page of voided numbers arrives. */
export function useSequenceContinuityDetail(id: string, params: PageParams) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: continuityKeys.detail(id, params),
    queryFn: () => send((token) => getSequenceContinuity(token, id, params)),
    placeholderData: keepPreviousData,
  });
}
