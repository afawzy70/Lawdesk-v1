package com.lawdesk.courts;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.lawdesk.api.FieldErrorException;

/** Reads the normalised UTF-8 CSV of the dataset (RFC 4180 quoting). The header must carry every expected column. */
final class CircuitCsv {

    static final List<String> COLUMNS = List.of("source_sheet", "source_row", "seq", "circuit_type", "circuit_number",
            "name_ar", "location", "venue_hall", "sitting_days", "formation", "member_count", "notes");

    /** One record: the 1-based line of the file and the values in {@link #COLUMNS} order. */
    record Record(int line, List<String> values) {
        String get(String column) {
            return values.get(COLUMNS.indexOf(column));
        }
    }

    private CircuitCsv() {
    }

    static List<Record> parse(byte[] bytes) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new FieldErrorException("file", "Utf8");
        }
        if (text.startsWith("﻿")) {
            text = text.substring(1);
        }
        List<List<String>> lines = split(text);
        if (lines.isEmpty()) {
            throw new FieldErrorException("file", "Header");
        }
        List<String> header = lines.get(0).stream().map(String::strip).toList();
        int[] position = new int[COLUMNS.size()];
        for (int i = 0; i < COLUMNS.size(); i++) {
            position[i] = header.indexOf(COLUMNS.get(i));
            if (position[i] < 0) {
                throw new FieldErrorException("file", "Header");
            }
        }
        List<Record> records = new ArrayList<>();
        for (int n = 1; n < lines.size(); n++) {
            List<String> cells = lines.get(n);
            if (cells.size() == 1 && cells.get(0).isEmpty()) {
                continue;
            }
            String[] values = new String[COLUMNS.size()];
            for (int i = 0; i < values.length; i++) {
                values[i] = position[i] < cells.size() ? cells.get(position[i]) : "";
            }
            records.add(new Record(n + 1, Arrays.asList(values)));
        }
        return records;
    }

    private static List<List<String>> split(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                row.add(cell.toString());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else {
                cell.append(c);
            }
        }
        if (quoted) {
            throw new FieldErrorException("file", "Quote");
        }
        if (cell.length() > 0 || !row.isEmpty()) {
            row.add(cell.toString());
            rows.add(row);
        }
        return rows;
    }
}
