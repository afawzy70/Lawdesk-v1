import { useLoad } from '../pleadings/useLoad';
import { listCaseMembers } from '../cases/api';

/** The active members of the legal department: the researchers and the people who can be given access. */
export function useMembers() {
  return useLoad((signal) => listCaseMembers(signal), []).data ?? [];
}
