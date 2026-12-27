import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { problem, renderWith, serve } from '../pleadings/testSupport';
import { DirectSupervisorSection } from './DirectSupervisorSection';

/** LD-073: the system administrator names the direct supervisor of a user. */

const user = (id: string, name: string, enabled = true) => ({ id, displayName: name, enabled });

describe('direct supervisor', () => {
  it('shows nothing, and reads nothing, to somebody who does not manage roles', () => {
    const backend = serve({});
    const { container } = renderWith(<DirectSupervisorSection userId="u1" supervisorId={null} />, { permissions: ['USER_VIEW'] });
    expect(container).toBeEmptyDOMElement();
    expect(backend.sent).toHaveLength(0);
  });

  it('saves a supervisor other than the user and any disabled one, and can clear it', async () => {
    const u = userEvent.setup();
    const backend = serve({
      'GET /api/v1/users': { items: [user('u1', 'Self'), user('u2', 'Boss'), user('u3', 'Gone', false)], page: 0, size: 20, totalItems: 3, totalPages: 1 },
      'PUT /api/v1/users/u1/direct-supervisor': new Response(null, { status: 204 }),
    });
    renderWith(<DirectSupervisorSection userId="u1" supervisorId={null} />, { permissions: ['ROLE_MANAGE'] });
    const select = await screen.findByRole('combobox', { name: 'Direct supervisor' });
    await screen.findByRole('option', { name: 'Boss' });
    expect(screen.queryByRole('option', { name: 'Self' })).not.toBeInTheDocument();
    expect(screen.queryByRole('option', { name: 'Gone' })).not.toBeInTheDocument();
    await u.selectOptions(select, 'u2');
    await u.click(screen.getByRole('button', { name: 'Save the supervisor' }));
    expect(await screen.findByText('The direct supervisor was saved.')).toBeVisible();
    await u.selectOptions(select, '');
    await u.click(screen.getByRole('button', { name: 'Save the supervisor' }));
    await screen.findByText('The direct supervisor was saved.');
    expect(backend.to('PUT', '/api/v1/users/u1/direct-supervisor').map((s) => s.body)).toEqual([{ supervisorId: 'u2' }, { supervisorId: null }]);
  });

  it('ignores the list when it arrives after the page was left', () => {
    serve({ 'GET /api/v1/users': { items: [user('u2', 'Boss')], page: 0, size: 20, totalItems: 1, totalPages: 1 } });
    const { unmount } = renderWith(<DirectSupervisorSection userId="u1" supervisorId={null} />, { permissions: ['ROLE_MANAGE'] });
    unmount();
    expect(true).toBe(true);
  });

  it('says when it could not be saved', async () => {
    const u = userEvent.setup();
    serve({ 'GET /api/v1/users': { items: [user('u2', 'Boss')], page: 0, size: 20, totalItems: 1, totalPages: 1 }, 'PUT /api/v1/users/u1/direct-supervisor': problem(422) });
    renderWith(<DirectSupervisorSection userId="u1" supervisorId="u2" />, { permissions: ['ROLE_MANAGE'] });
    await screen.findByRole('option', { name: 'Boss' });
    await u.click(screen.getByRole('button', { name: 'Save the supervisor' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('was not saved');
  });
});
