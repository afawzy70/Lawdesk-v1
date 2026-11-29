package com.lawdesk.courts;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.api.PageResponse;

/** Reads imported circuits: Arabic search and filters by court, level, circuit type and governorate. */
@Service
public class CircuitQueryService {

    public record CircuitView(UUID id, UUID courtId, String courtCode, String courtNameAr, CourtLevel level,
            String circuitType, int circuitNumber, String nameAr, String locationAr, String governorate,
            String venueHall, String sittingDays, String benchFormation, Integer memberCount, String notes,
            String sourceYear, String sourceSheet, int sourceRow, boolean active) {
    }

    public record TypeGroup(CourtLevel level, List<String> values) {
    }

    public record Filters(List<String> governorates, List<TypeGroup> types, List<String> sourceYears) {
    }

    private final JdbcTemplate jdbc;

    CircuitQueryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public PageResponse<CircuitView> search(UUID courtId, CourtLevel level, String type, String governorate, String q,
            Boolean active, String sourceYear, Pageable pageable) {
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" where 1 = 1");
        if (courtId != null) {
            where.append(" and c.court_id = ?");
            args.add(courtId);
        }
        if (level != null) {
            where.append(" and k.level = ?");
            args.add(level.name());
        }
        if (type != null && !type.isBlank()) {
            where.append(" and c.circuit_type = ?");
            args.add(type.strip());
        }
        if (governorate != null && !governorate.isBlank()) {
            where.append(" and c.governorate = ?");
            args.add(governorate.strip());
        }
        if (active != null) {
            where.append(" and c.active = ?");
            args.add(active);
        }
        if (sourceYear != null && !sourceYear.isBlank()) {
            where.append(" and c.source_year = ?");
            args.add(sourceYear.strip());
        }
        // Every word typed must appear in the normalised text; LIKE wildcards in the input are literal.
        for (String word : ArabicText.normalize(q).split(" ")) {
            if (!word.isEmpty()) {
                where.append(" and c.search_text like ? escape '\\'");
                args.add("%" + word.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
            }
        }
        String from = " from court_circuit c join court k on k.id = c.court_id" + where;
        Long total = jdbc.queryForObject("select count(*)" + from, Long.class, args.toArray());
        Pageable page = PageRequest.of(pageable.getPageNumber(), Math.min(pageable.getPageSize(), 100));
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(page.getPageSize());
        pageArgs.add(page.getOffset());
        List<CircuitView> items = jdbc.query("""
                select c.*, k.code as court_code, k.name_ar as court_name_ar, k.level as court_level"""
                + from + " order by k.level, c.circuit_type, c.circuit_number, c.name_ar, c.id limit ? offset ?",
                (rs, n) -> new CircuitView(rs.getObject("id", UUID.class), rs.getObject("court_id", UUID.class),
                        rs.getString("court_code"), rs.getString("court_name_ar"),
                        CourtLevel.valueOf(rs.getString("court_level")), rs.getString("circuit_type"),
                        rs.getInt("circuit_number"), rs.getString("name_ar"), rs.getString("location_ar"),
                        rs.getString("governorate"), rs.getString("venue_hall"), rs.getString("sitting_days"),
                        rs.getString("bench_formation"), rs.getObject("member_count", Integer.class),
                        rs.getString("notes"), rs.getString("source_year"), rs.getString("source_sheet"),
                        rs.getInt("source_row"), rs.getBoolean("active")),
                pageArgs.toArray());
        long count = total == null ? 0 : total;
        return new PageResponse<>(items, page.getPageNumber(), page.getPageSize(), count,
                (int) ((count + page.getPageSize() - 1) / page.getPageSize()));
    }

    @Transactional(readOnly = true)
    public Filters filters() {
        List<String> governorates = jdbc.queryForList(
                "select distinct governorate from court_circuit where governorate is not null order by governorate",
                String.class);
        Map<CourtLevel, List<String>> byLevel = new LinkedHashMap<>();
        jdbc.query("""
                select distinct k.level, c.circuit_type from court_circuit c join court k on k.id = c.court_id
                order by k.level, c.circuit_type""", rs -> {
            byLevel.computeIfAbsent(CourtLevel.valueOf(rs.getString(1)), l -> new ArrayList<>()).add(rs.getString(2));
        });
        List<String> years = jdbc.queryForList("select distinct source_year from court_circuit order by source_year",
                String.class);
        return new Filters(governorates, byLevel.entrySet().stream().map(e -> new TypeGroup(e.getKey(), e.getValue()))
                .toList(), years);
    }
}
