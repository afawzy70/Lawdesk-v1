import type { circuitsEn } from './circuits.en';

/** Arabic judicial circuit messages; exactly the keys of circuits.en.ts. */
export const circuitsAr: Record<keyof typeof circuitsEn, string> = {
  'circuits.title': 'الدائرة القضائية (اختياري)',
  'circuits.type': 'نوع الدائرة',
  'circuits.governorate': 'المحافظة',
  'circuits.any': 'الكل',
  'circuits.search': 'ابحث في الدوائر',
  'circuits.choose': 'اختر دائرة',
  'circuits.details': 'تفاصيل الدائرة',
  'circuits.sittingDays': 'أيام الانعقاد',
  'circuits.venue': 'المقر والقاعة',
  'circuits.formation': 'التشكيل',
  'circuits.notes': 'ملاحظات',
  'circuits.source': 'المصدر',
  'circuits.sourceValue': 'بيانات مُورَّدة للعام {year}، لم يُتحقق منها بصورة مستقلة',
  'circuits.unknown': 'غير مذكور في المصدر',
  'circuits.recorded': 'الدائرة',
  'circuits.error.CIRCUIT_COURT_MISMATCH': 'الدائرة لا تتبع المحكمة المختارة.',
  'circuits.error.CIRCUIT_INACTIVE': 'الدائرة لم تعد مفعّلة.',
};
