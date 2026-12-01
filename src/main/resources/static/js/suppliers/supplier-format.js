/* ==========================================================================
   supplier-format.js — regras e formatos compartilhados pelas telas de
   Fornecedores (cadastro, controle e configurações): CNPJ alfanumérico,
   telefone, CEP, tipos de arquivo, tom do resultado da qualificação e a
   situação de validade de cada documento.
   ========================================================================== */

import { url } from '../api.js';
import { normalize } from '../ui.js';
import { todayIso, fromIso, formatDay, intFormat } from '../format.js';

// Mesmo id fixo do SupplierQualificationService: só "Aprovado" dispensa a observação do resultado
export const APPROVED_RESULT_ID = 1;

// Documento com validade entra em "vence em breve" a partir de 7 dias antes da data
export const EXPIRY_WARNING_DAYS = 7;

export const UFS = ['AC', 'AL', 'AP', 'AM', 'BA', 'CE', 'DF', 'ES', 'GO', 'MA', 'MT', 'MS', 'MG', 'PA', 'PB', 'PR', 'PE', 'PI', 'RJ', 'RN', 'RS', 'RO', 'RR', 'SC', 'SP', 'SE', 'TO'];

export const MB = 1024 * 1024;

/* Textos e números --------------------------------------------------------- */

export const onlyDigits = (text) => String(text ?? '').replace(/\D/g, '');
export const cnpjChars = (text) => String(text ?? '').toUpperCase().replace(/[^0-9A-Z]/g, '').slice(0, 14);

export function plural(count, one, many) {
    return `${intFormat.format(count)} ${count === 1 ? one : many}`;
}

// "12ABC34501DE35" -> "12.ABC.345/01DE-35" (CNPJ alfanumérico: letras nas 12 primeiras posições)
export function formatCnpj(text) {
    const c = cnpjChars(text);
    let out = c.slice(0, 2);
    if (c.length > 2) out += `.${c.slice(2, 5)}`;
    if (c.length > 5) out += `.${c.slice(5, 8)}`;
    if (c.length > 8) out += `/${c.slice(8, 12)}`;
    if (c.length > 12) out += `-${c.slice(12, 14)}`;
    return out;
}

// Dígito verificador do CNPJ alfanumérico: cada caractere vale (código ASCII - 48), pesos 2..9 da direita para a esquerda
function cnpjCheckDigit(body) {
    let sum = 0;
    let weight = 2;
    for (let i = body.length - 1; i >= 0; i--) {
        sum += (body.charCodeAt(i) - 48) * weight;
        weight = weight === 9 ? 2 : weight + 1;
    }
    const rest = sum % 11;
    return rest < 2 ? 0 : 11 - rest;
}

export function isValidCnpj(cnpj) {
    if (!/^[0-9A-Z]{12}\d{2}$/.test(cnpj) || /^(.)\1{13}$/.test(cnpj)) return false;
    const first = cnpjCheckDigit(cnpj.slice(0, 12));
    const second = cnpjCheckDigit(cnpj.slice(0, 12) + first);
    return cnpj.slice(12) === `${first}${second}`;
}

export function formatPhone(text) {
    const d = onlyDigits(text).slice(0, 11);
    if (!d) return '';
    if (d.length <= 2) return `(${d}`;
    const rest = d.slice(2);
    const split = d.length === 11 ? 5 : 4;
    if (rest.length <= split) return `(${d.slice(0, 2)}) ${rest}`;
    return `(${d.slice(0, 2)}) ${rest.slice(0, split)}-${rest.slice(split)}`;
}

export function formatZip(text) {
    const d = onlyDigits(text).slice(0, 8);
    return d.length > 5 ? `${d.slice(0, 5)}-${d.slice(5)}` : d;
}

const sizeFormat = new Intl.NumberFormat('pt-BR', { maximumFractionDigits: 1 });

export function formatSize(bytes) {
    if (bytes < MB) return `${Math.max(1, Math.round(bytes / 1024))} KB`;
    return `${sizeFormat.format(bytes / MB)} MB`;
}

/* Arquivos ----------------------------------------------------------------- */

// Extensões aceitas (o backend confere o conteúdo de verdade) e o selo de cada uma
export const FILE_KINDS = {
    pdf: { label: 'PDF', tone: 'pdf' },
    jpg: { label: 'JPG', tone: 'img' },
    jpeg: { label: 'JPG', tone: 'img' },
    png: { label: 'PNG', tone: 'img' },
    doc: { label: 'DOC', tone: 'doc' },
    docx: { label: 'DOC', tone: 'doc' },
    xls: { label: 'XLS', tone: 'xls' },
    xlsx: { label: 'XLS', tone: 'xls' },
};

// Aceita um File ({ name }) ou o file de um documento da API ({ originalName })
export function fileKind(file) {
    const name = file?.name ?? file?.originalName ?? '';
    const extension = name.includes('.') ? name.split('.').pop().toLowerCase() : '';
    return FILE_KINDS[extension] ?? null;
}

// Arquivo de um documento (vigente ou histórico); PDF e imagem abrem no navegador, o resto baixa
export function fileUrl(document) {
    return url(`api/supplier-qualifications/${document.qualificationId}/documents/${document.id}/file`);
}

export function opensInline(document) {
    const type = document.file?.contentType ?? '';
    return type === 'application/pdf' || (type.startsWith('image/') && type !== 'image/svg+xml');
}

/* Resultado da qualificação ------------------------------------------------ */

export const RESULT_HINTS = {
    approved: 'Pode fornecer sem ressalvas.',
    restricted: 'Pode fornecer, com pontos a acompanhar.',
    rejected: 'Não está apto a fornecer.',
};

// Aceita uma linha de resultado ({ id, name }) ou uma ficha ({ resultId, resultName })
export function resultTone(row) {
    if (!row) return 'neutral';
    const id = row.resultId ?? row.id;
    if (id === APPROVED_RESULT_ID) return 'approved';
    return normalize(row.resultName ?? row.name).includes('reprov') ? 'rejected' : 'restricted';
}

/* Validade dos documentos -------------------------------------------------- */

const DAY = 24 * 60 * 60 * 1000;

// Dias corridos de hoje até a data (negativo = já passou)
export function daysUntil(iso) {
    return Math.round((fromIso(iso) - fromIso(todayIso())) / DAY);
}

// Ordem de urgência: quanto menor, mais grave
export const DOC_STATUS_ORDER = { expired: 0, expiring: 1, valid: 2, noExpiry: 3 };

export function docStatus(document) {
    if (!document.hasExpiry || !document.expiryDate) return 'noExpiry';
    const days = daysUntil(document.expiryDate);
    if (days < 0) return 'expired';
    if (days <= EXPIRY_WARNING_DAYS) return 'expiring';
    return 'valid';
}

export function docStatusText(document) {
    const status = docStatus(document);
    if (status === 'noExpiry') return 'Sem validade';
    const days = daysUntil(document.expiryDate);
    if (status === 'expired') return days === -1 ? 'Venceu ontem' : `Vencido há ${plural(-days, 'dia', 'dias')}`;
    if (status === 'expiring') {
        if (days === 0) return 'Vence hoje';
        return days === 1 ? 'Vence amanhã' : `Vence em ${plural(days, 'dia', 'dias')}`;
    }
    return `Válido até ${formatDay(document.expiryDate)}`;
}

// Mais urgente primeiro; entre os de mesma situação, a data mais próxima e depois o nome
export function compareDocuments(a, b) {
    return (DOC_STATUS_ORDER[docStatus(a)] - DOC_STATUS_ORDER[docStatus(b)])
        || String(a.expiryDate ?? '9999').localeCompare(String(b.expiryDate ?? '9999'))
        || String(a.name).localeCompare(String(b.name), 'pt-BR');
}

/**
 * Situação documental de um fornecedor a partir dos documentos vigentes:
 * a pior entre eles (vencido > vence em breve > em dia) ou "none" sem documentos.
 */
export function supplierDocHealth(documents = []) {
    const counts = { expired: 0, expiring: 0, valid: 0, noExpiry: 0 };
    documents.forEach((document) => { counts[docStatus(document)]++; });

    let status = 'none';
    if (counts.expired) status = 'expired';
    else if (counts.expiring) status = 'expiring';
    else if (documents.length) status = 'ok';

    // Próximo vencimento (o mais urgente com data), para o texto e a ordenação
    const next = documents.filter((document) => document.hasExpiry && document.expiryDate).sort(compareDocuments)[0] ?? null;
    return { status, counts, total: documents.length, next };
}

export function healthText(health) {
    if (health.status === 'none') return 'Sem documentos';
    if (health.status === 'expired') return health.counts.expired === 1 ? '1 vencido' : `${intFormat.format(health.counts.expired)} vencidos`;
    if (health.status === 'expiring') {
        const days = daysUntil(health.next.expiryDate);
        if (health.counts.expiring > 1) return `${intFormat.format(health.counts.expiring)} vencem em breve`;
        return days === 0 ? '1 vence hoje' : `1 vence em ${plural(days, 'dia', 'dias')}`;
    }
    return 'Em dia';
}

// Ordem de urgência da situação do fornecedor (para ordenar a lista)
export const HEALTH_ORDER = { expired: 0, expiring: 1, none: 2, ok: 3 };
