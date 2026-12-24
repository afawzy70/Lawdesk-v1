import { createContext, useContext } from 'react';

/** What the administrator's mode offers the screens (LD-076). */
export interface AdminModeValue {
  /** The signed-in user holds the right to manage roles, so the mode can be offered. */
  available: boolean;
  enabled: boolean;
  /** Asks for the confirmation before turning it on; turning it off needs none. */
  toggle: () => void;
}

export const AdminModeContext = createContext<AdminModeValue>({ available: false, enabled: false, toggle: () => undefined });

export function useAdminMode(): AdminModeValue {
  return useContext(AdminModeContext);
}
