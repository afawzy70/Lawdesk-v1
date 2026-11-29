package com.lawdesk.documents;

import java.util.Optional;

/** The signature check of uploads, for modules that store files of their own (LD-064). */
public final class UploadedFileTypes {

    private UploadedFileTypes() {
    }

    /** The media type the bytes really are, or empty when it is none LawDesk verifies. */
    public static Optional<String> mediaTypeOf(byte[] content) {
        return FileFormats.detect(content).map(FileFormats.Detected::mediaType);
    }
}
