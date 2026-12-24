import { useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { setOverrideGate } from '../../api/http';
import { useI18n } from '../../i18n/I18nContext';
import { AuthContext } from '../auth/AuthContext';
import { AdminModeContext, useAdminMode, type AdminModeValue } from './AdminModeContext';

/** LD-076: the administrator's mode, its confirmation and the reason asked for every change made in it. */

const MIN_REASON = 10;

interface Asking {
  method: string;
  path: string;
  resolve: (reason: string | null) => void;
}

export function AdminModeProvider({ children }: { children: ReactNode }) {
  const { t } = useI18n();
  const auth = useContext(AuthContext);
  const available = auth?.state.status === 'signedIn' && auth.state.me.permissions.includes('ROLE_MANAGE');
  const [enabled, setEnabled] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [asking, setAsking] = useState<Asking | null>(null);
  const [reason, setReason] = useState('');
  const on = useRef(false);
  useEffect(() => {
    on.current = enabled && available;
  }, [enabled, available]);

  const ask = useCallback(
    (method: string, path: string) =>
      new Promise<string | null>((resolve) => {
        setReason('');
        setAsking({ method, path, resolve });
      }),
    [],
  );

  useEffect(() => {
    setOverrideGate({ enabled: () => on.current, reason: ask });
    return () => {
      setOverrideGate(null);
    };
  }, [ask]);

  const value = useMemo<AdminModeValue>(
    () => ({
      available,
      enabled: enabled && available,
      toggle: () => {
        if (enabled) setEnabled(false);
        else setConfirming(true);
      },
    }),
    [available, enabled],
  );

  const answer = (given: string | null) => {
    asking?.resolve(given);
    setAsking(null);
  };

  return (
    <AdminModeContext.Provider value={value}>
      {enabled && available ? (
        <p className="admin-mode-banner" role="status">
          {t('adminMode.banner')}
        </p>
      ) : null}
      {children}
      {confirming ? (
        <div className="admin-mode-dialog" role="dialog" aria-modal="true" aria-label={t('adminMode.confirmTitle')}>
          <h2>{t('adminMode.confirmTitle')}</h2>
          <p>{t('adminMode.confirmText')}</p>
          <button
            type="button"
            onClick={() => {
              setEnabled(true);
              setConfirming(false);
            }}
          >
            {t('adminMode.confirm')}
          </button>
          <button
            type="button"
            onClick={() => {
              setConfirming(false);
            }}
          >
            {t('adminMode.cancel')}
          </button>
        </div>
      ) : null}
      {asking === null ? null : (
        <div className="admin-mode-dialog" role="dialog" aria-modal="true" aria-label={t('adminMode.reasonTitle')}>
          <h2>{t('adminMode.reasonTitle')}</h2>
          <p>{t('adminMode.reasonText')}</p>
          <label>
            {t('adminMode.reason')}
            <textarea
              rows={3}
              maxLength={500}
              value={reason}
              onChange={(event) => {
                setReason(event.target.value);
              }}
            />
          </label>
          <button
            type="button"
            disabled={reason.trim().length < MIN_REASON}
            onClick={() => {
              answer(reason.trim());
            }}
          >
            {t('adminMode.proceed')}
          </button>
          <button
            type="button"
            onClick={() => {
              answer(null);
            }}
          >
            {t('adminMode.cancel')}
          </button>
        </div>
      )}
    </AdminModeContext.Provider>
  );
}

/** The switch of the mode, shown in the header to an administrator only. */
export function AdminModeSwitch() {
  const { t } = useI18n();
  const { available, enabled, toggle } = useAdminMode();
  if (!available) return null;
  return (
    <button type="button" className="link-button" aria-pressed={enabled} onClick={toggle}>
      {t('adminMode.switch')}
    </button>
  );
}
