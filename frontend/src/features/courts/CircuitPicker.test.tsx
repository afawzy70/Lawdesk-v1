import { configure, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { MemoryRouter } from 'react-router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { LocaleProvider } from '../../i18n/LocaleProvider';
import { CircuitPicker } from './CircuitPicker';
import type { Circuit, CircuitFilters } from './circuitsApi';
import * as api from './circuitsApi';

configure({ asyncUtilTimeout: 8000 });
vi.setConfig({ testTimeout: 30_000 });

/** LD-060: choosing the judicial circuit of a court: Arabic search, filters, sitting days and venue, unknown stays unknown. */

vi.mock('./circuitsApi', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./circuitsApi')>()),
  getCircuitFilters: vi.fn(),
  listCircuitsPage: vi.fn(),
}));

const FILTERS: CircuitFilters = {
  governorates: ['العاصمة', 'حولي'],
  types: [{ level: 'APPEAL', values: ['أسرة', 'جزائي'] }],
  sourceYears: ['2026-2027'],
};

const circuit = (overrides: Partial<Circuit>): Circuit => ({
  id: 'c1',
  courtId: 'court-1',
  courtCode: 'KW-APPEAL',
  courtNameAr: 'محكمة الاستئناف',
  level: 'APPEAL',
  circuitType: 'جزائي',
  circuitNumber: 1,
  nameAr: 'الدائرة الجزائية الأولي',
  locationAr: 'العاصمة',
  governorate: 'العاصمة',
  venueHall: 'قصر العدل الجديد - قاعة 102 - الدور 13',
  sittingDays: 'الأحد 9:30 ص + الاثنين 9:30 ص',
  benchFormation: 'هيئة',
  memberCount: 3,
  notes: null,
  sourceYear: '2026-2027',
  sourceSheet: 'الاستئناف',
  sourceRow: 3,
  active: true,
  ...overrides,
});

function Harness({ courtId, level = 'APPEAL' }: { courtId: string; level?: 'APPEAL' | 'FIRST_INSTANCE' }) {
  const [value, setValue] = useState('');
  return <CircuitPicker courtId={courtId} level={level} value={value} onChange={setValue} selectProps={{ id: 'circuit' }} />;
}

function renderPicker(courtId: string, level?: 'APPEAL' | 'FIRST_INSTANCE') {
  return render(
    <MemoryRouter initialEntries={['/?lang=ar']}>
      <LocaleProvider>
        <Harness courtId={courtId} {...(level ? { level } : {})} />
      </LocaleProvider>
    </MemoryRouter>,
  );
}

const page = (items: Circuit[]) => Promise.resolve({ items, totalItems: items.length, totalPages: 1 });

describe('CircuitPicker', () => {
  beforeEach(() => {
    vi.mocked(api.getCircuitFilters).mockResolvedValue(FILTERS);
    vi.mocked(api.listCircuitsPage).mockImplementation((query) =>
      page(query.type === 'أسرة' ? [circuit({ id: 'c2', circuitType: 'أسرة', nameAr: 'دائرة الأسرة الأولى', venueHall: null, sittingDays: null })] : [circuit({})]),
    );
  });

  it('shows nothing until a court is chosen, or when the court level has no imported circuits', async () => {
    const { container, rerender } = renderPicker('');
    await waitFor(() => {
      expect(api.getCircuitFilters).toHaveBeenCalled();
    });
    expect(container.querySelector('.circuit-picker')).toBeNull();
    rerender(
      <MemoryRouter initialEntries={['/?lang=ar']}>
        <LocaleProvider>
          <Harness courtId="court-1" level="FIRST_INSTANCE" />
        </LocaleProvider>
      </MemoryRouter>,
    );
    expect(container.querySelector('.circuit-picker')).toBeNull();
  });

  it('lists the circuits of the court in Arabic and shows the sitting days and venue of the choice', async () => {
    renderPicker('court-1');
    await userEvent.selectOptions(await screen.findByLabelText('نوع الدائرة'), 'جزائي');
    const option = await screen.findByRole('option', { name: 'جزائي 1 — الدائرة الجزائية الأولي (العاصمة)' });
    await userEvent.selectOptions(option.parentElement as HTMLSelectElement, option);
    expect(await screen.findByText('الأحد 9:30 ص + الاثنين 9:30 ص')).toBeInTheDocument();
    expect(screen.getByText('قصر العدل الجديد - قاعة 102 - الدور 13')).toBeInTheDocument();
  });

  it('filters by circuit type and keeps missing venue and days as unknown', async () => {
    renderPicker('court-1');
    await userEvent.selectOptions(await screen.findByLabelText('نوع الدائرة'), 'أسرة');
    await waitFor(() => {
      expect(api.listCircuitsPage).toHaveBeenLastCalledWith(expect.objectContaining({ courtId: 'court-1', type: 'أسرة' }), 0, expect.anything());
    });
    const option = await screen.findByRole('option', { name: /دائرة الأسرة الأولى/ });
    await userEvent.selectOptions(option.parentElement as HTMLSelectElement, option);
    expect((await screen.findAllByText('غير مذكور في المصدر')).length).toBe(2);
  });
});
