package com.lawdesk.courts;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The three worksheets of the owner's workbook and the court each one stands for. A worksheet is a court, never a
 * circuit: the 853 rows are circuits that belong to these three courts.
 */
final class CircuitSheets {

    record Sheet(String name, CourtLevel level, String code, String courtNameAr, String courtNameEn) {
    }

    static final List<Sheet> ALL = List.of(
            new Sheet("الكلية وجزئياتها", CourtLevel.FIRST_INSTANCE, "KW-FIRST", "المحكمة الكلية وجزئياتها",
                    "Court of First Instance and its partial courts (Kuwait)"),
            new Sheet("الاستئناف", CourtLevel.APPEAL, "KW-APPEAL", "محكمة الاستئناف", "Court of Appeal (Kuwait)"),
            new Sheet("التمييز", CourtLevel.CASSATION, "KW-CASSATION", "محكمة التمييز", "Court of Cassation (Kuwait)"));

    /** The governorates the workbook names; any other location text stays a location and is not guessed into one. */
    static final Set<String> GOVERNORATES = Set.of("العاصمة", "حولي", "الأحمدي", "الفروانية", "الجهراء", "مبارك الكبير");

    private CircuitSheets() {
    }

    static Optional<Sheet> byName(String name) {
        return ALL.stream().filter(s -> s.name().equals(name)).findFirst();
    }
}
