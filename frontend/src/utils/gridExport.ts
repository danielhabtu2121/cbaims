import * as XLSX from 'xlsx';
import jsPDF from 'jspdf';
import autoTable from 'jspdf-autotable';

export interface ExportColumnDef<T> {
  header: string;
  getValue: (row: T) => any;
  align?: 'left' | 'center' | 'right';
}

export type ExportFormat = 'CSV' | 'XLSX' | 'PDF';

function formatExportCell(val: any): string {
  if (val === null || val === undefined) return '';
  if (typeof val === 'number') {
    return Number.isFinite(val) ? String(val) : '';
  }
  if (typeof val === 'boolean') {
    return val ? 'Yes' : 'No';
  }
  if (val instanceof Date) {
    return val.toISOString();
  }
  return String(val);
}

function formatPdfCell(val: any): string {
  if (val === null || val === undefined) return '—';
  if (typeof val === 'number') {
    if (!Number.isFinite(val)) return '—';
    return val.toLocaleString('en-US', {
      maximumFractionDigits: Number.isInteger(val) ? 0 : 2,
    });
  }
  const s = String(val).trim();
  return s || '—';
}

function sanitizeFileSlug(prefix: string): string {
  const clean = (prefix || 'cbaims_export')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '');
  return clean || 'cbaims_export';
}

export function exportRowsAsCsv<T>(
  rows: T[],
  columns: ExportColumnDef<T>[],
  fileNamePrefix: string
): void {
  const headers = columns.map((c) => `"${String(c.header).replace(/"/g, '""')}"`).join(',');
  const csvLines = rows.map((row) =>
    columns
      .map((c) => {
        const raw = formatExportCell(c.getValue(row));
        return `"${raw.replace(/"/g, '""')}"`;
      })
      .join(',')
  );
  const csvContent = '\uFEFF' + [headers, ...csvLines].join('\r\n');
  const blob = new Blob([csvContent], { type: 'text/csv;charset=utf-8;' });
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = `${sanitizeFileSlug(fileNamePrefix)}_${new Date().toISOString().slice(0, 10)}.csv`;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  URL.revokeObjectURL(url);
}

export function exportRowsAsXlsx<T>(
  rows: T[],
  columns: ExportColumnDef<T>[],
  fileNamePrefix: string,
  sheetName = 'Export'
): void {
  const sheetRows = rows.map((row) => {
    const obj: Record<string, any> = {};
    columns.forEach((c) => {
      const val = c.getValue(row);
      if (typeof val === 'number' && Number.isFinite(val)) {
        obj[c.header] = val;
      } else {
        obj[c.header] = formatExportCell(val);
      }
    });
    return obj;
  });

  const ws = XLSX.utils.json_to_sheet(sheetRows, {
    header: columns.map((c) => c.header),
  });
  ws['!cols'] = columns.map((c) => {
    const maxLen = Math.max(
      c.header.length,
      ...rows.slice(0, 200).map((r) => formatExportCell(c.getValue(r)).length)
    );
    return { wch: Math.min(Math.max(maxLen + 3, 12), 40) };
  });

  const wb = XLSX.utils.book_new();
  const safeSheetName = (sheetName || 'Export').replace(/[\\/?*[\]:]/g, '').slice(0, 31) || 'Export';
  XLSX.utils.book_append_sheet(wb, ws, safeSheetName);
  XLSX.writeFile(wb, `${sanitizeFileSlug(fileNamePrefix)}_${new Date().toISOString().slice(0, 10)}.xlsx`);
}

export function exportRowsAsPdf<T>(
  rows: T[],
  columns: ExportColumnDef<T>[],
  title: string,
  subtitle: string | undefined,
  fileNamePrefix: string
): void {
  const landscape = columns.length > 6;
  const doc = new jsPDF({
    orientation: landscape ? 'landscape' : 'portrait',
    unit: 'mm',
    format: 'a4',
  });
  const pageWidth = doc.internal.pageSize.getWidth();

  doc.setFillColor(0, 32, 91);
  doc.rect(0, 0, pageWidth, 21, 'F');
  doc.setTextColor(255, 255, 255);
  doc.setFont('helvetica', 'bold');
  doc.setFontSize(12);
  doc.text(`DASHEN BANK S.C. — ${(title || 'CBAIMS PORTFOLIO EXPORT').toUpperCase()}`, 12, 9.5);
  doc.setFont('helvetica', 'normal');
  doc.setFontSize(8);
  const metaLine = [
    `Generated: ${new Date().toISOString().replace('T', ' ').substring(0, 19)}`,
    `Records: ${rows.length.toLocaleString()}`,
    subtitle ? subtitle.slice(0, 95) : '',
  ]
    .filter(Boolean)
    .join('  |  ');
  doc.text(metaLine, 12, 16);

  const columnStyles: Record<number, { halign?: 'left' | 'center' | 'right' }> = {};
  columns.forEach((col, idx) => {
    if (col.align) {
      columnStyles[idx] = { halign: col.align };
    }
  });

  autoTable(doc, {
    startY: 25,
    head: [columns.map((c) => c.header)],
    body: rows.map((row) => columns.map((c) => formatPdfCell(c.getValue(row)))),
    theme: 'grid',
    showHead: 'everyPage',
    horizontalPageBreak: true,
    styles: {
      fontSize: columns.length > 10 ? 6.5 : 7.5,
      cellPadding: 2,
      overflow: 'linebreak',
      textColor: [30, 41, 59],
    },
    headStyles: {
      fillColor: [0, 32, 91],
      textColor: [255, 255, 255],
      fontStyle: 'bold',
      fontSize: columns.length > 10 ? 6.8 : 7.8,
    },
    alternateRowStyles: {
      fillColor: [248, 250, 252],
    },
    columnStyles,
    margin: { left: 10, right: 10, top: 24, bottom: 12 },
  });

  doc.save(`${sanitizeFileSlug(fileNamePrefix)}_${new Date().toISOString().slice(0, 10)}.pdf`);
}

export async function fetchAllPagedRecords<T>(
  fetchPage: (page: number, size: number) => Promise<{ content?: T[]; totalPages?: number }>,
  pageSize = 200,
  maxPages = 50
): Promise<T[]> {
  const collected: T[] = [];
  for (let page = 0; page < maxPages; page++) {
    const res = await fetchPage(page, pageSize);
    const items = Array.isArray(res?.content) ? res.content : [];
    collected.push(...items);
    const totalPages = typeof res?.totalPages === 'number' ? res.totalPages : 1;
    if (items.length < pageSize || page + 1 >= totalPages) {
      break;
    }
  }
  return collected;
}
