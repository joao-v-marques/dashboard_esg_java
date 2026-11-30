package com.joao_v_marques.dashboard_esg.shared.storage;

import org.springframework.http.MediaType;

// Tipos MIME aceitos pelas FilePolicy dos módulos, no formato devolvido pelo FileTypeDetector (Tika)
public final class FileTypes {

    public static final String PDF = MediaType.APPLICATION_PDF_VALUE;
    public static final String JPEG = MediaType.IMAGE_JPEG_VALUE;
    public static final String PNG = MediaType.IMAGE_PNG_VALUE;

    // Office legado (OLE2) e atual (OOXML)
    public static final String DOC = "application/msword";
    public static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    public static final String XLS = "application/vnd.ms-excel";
    public static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private FileTypes() {
    }
}
