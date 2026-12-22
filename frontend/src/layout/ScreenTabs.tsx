import type { ReactElement, ReactNode } from 'react';
import { useSearchParams } from 'react-router';
import type { Permission } from '../api/permissions';
import type { MessageKey } from '../i18n/catalog';
import { useI18n } from '../i18n/I18nContext';
import { useAuth } from '../features/auth/AuthContext';

export interface ScreenTab {
  key: string;
  label: MessageKey;
  /** The tab is offered when the user holds any of these; the server still checks every request. */
  requiresAny: readonly Permission[];
  content: ReactNode;
}

interface Props {
  label: MessageKey;
  tabs: readonly ScreenTab[];
  /** The query parameter that carries the open tab, so a link or a reload lands on the same one. */
  param?: string;
}

/** One screen made of the former separate screens: a row of tabs, the open one named in the address. Nothing is dropped. */
export function ScreenTabs({ label, tabs, param = 'tab' }: Props): ReactElement {
  const { t } = useI18n();
  const { state } = useAuth();
  const [params, setParams] = useSearchParams();
  const granted = new Set(state.status === 'signedIn' ? state.me.permissions : []);
  const offered = tabs.filter((tab) => tab.requiresAny.some((p) => granted.has(p)));
  const open = offered.find((tab) => tab.key === params.get(param)) ?? offered[0];

  return (
    <>
      <nav aria-label={t(label)} className="admin-tabs">
        <ul role="tablist">
          {offered.map((tab) => (
            <li key={tab.key} role="presentation">
              <button
                type="button"
                role="tab"
                aria-selected={tab === open}
                className="screen-tab"
                onClick={() => {
                  const next = new URLSearchParams(params);
                  next.set(param, tab.key);
                  setParams(next, { replace: true });
                }}
              >
                {t(tab.label)}
              </button>
            </li>
          ))}
        </ul>
      </nav>
      <div role="tabpanel">{open === undefined ? null : open.content}</div>
    </>
  );
}
