import { type SyntheticEvent, useContext, useEffect, useId, useState } from 'react';
import { useI18n } from '../../i18n/I18nContext';
import type { MessageKey } from '../../i18n/catalog';
import { listUsers, type UserView } from '../admin/api';
import { AuthContext } from '../auth/AuthContext';
import { setDirectSupervisor } from './api';

/** LD-073: the system administrator names who asks for changes on this user's cases; empty, the head of the section does. */
export function DirectSupervisorSection({ userId, supervisorId }: { userId: string; supervisorId: string | null }) {
  const { t } = useI18n();
  const state = useContext(AuthContext)?.state;
  const id = useId();
  const allowed = state?.status === 'signedIn' && state.me.permissions.includes('ROLE_MANAGE');
  const [users, setUsers] = useState<UserView[]>([]);
  const [chosen, setChosen] = useState(supervisorId ?? '');
  const [message, setMessage] = useState<{ key: MessageKey; failed: boolean } | null>(null);

  useEffect(() => {
    if (!allowed) return;
    let current = true;
    listUsers('', 0).then(
      (page) => {
        if (current) setUsers(page.items);
      },
      () => undefined,
    );
    return () => {
      current = false;
    };
  }, [allowed]);

  if (!allowed) return null;

  const save = async (event: SyntheticEvent) => {
    event.preventDefault();
    try {
      await setDirectSupervisor(userId, chosen === '' ? null : chosen);
      setMessage({ key: 'changes.supervisor.saved', failed: false });
    } catch {
      setMessage({ key: 'changes.supervisor.failed', failed: true });
    }
  };

  return (
    <form aria-label={t('changes.supervisor.title')} noValidate onSubmit={(e) => void save(e)}>
      <h2>{t('changes.supervisor.title')}</h2>
      {message === null ? null : <p role={message.failed ? 'alert' : 'status'}>{t(message.key)}</p>}
      <label htmlFor={id}>{t('changes.supervisor.title')}</label>
      <select
        id={id}
        value={chosen}
        onChange={(e) => {
          setChosen(e.target.value);
        }}
      >
        <option value="">{t('changes.supervisor.none')}</option>
        {users
          .filter((u) => u.id !== userId && u.enabled)
          .map((u) => (
            <option key={u.id} value={u.id}>
              {u.displayName}
            </option>
          ))}
      </select>
      <button type="submit">{t('changes.supervisor.save')}</button>
    </form>
  );
}
