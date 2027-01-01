import React, { useState, useMemo, useRef, useEffect } from 'react';
import { Search, Download, Eye, ArrowUpDown, ChevronLeft, ChevronRight, SlidersHorizontal, X, FileSpreadsheet, FileText, ChevronDown } from 'lucide-react';
import {
  ExportColumnDef,
  ExportFormat,
  exportRowsAsCsv,
  exportRowsAsXlsx,
  exportRowsAsPdf,
} from '../../utils/gridExport';

export interface ColumnDef<T> {
  header: string;
  accessorKey?: keyof T | string;
  getValue?: (row: T) => any;
  exportValue?: (row: T) => any;
  exportable?: boolean;
  cell?: (row: T) => React.ReactNode;
  align?: 'left' | 'center' | 'right';
  sortable?: boolean;
  filterable?: boolean;
}

interface ServerSidePagination {
  totalItems: number;
  currentPage: number; // 1-indexed
  pageSize: number;
  searchQuery: string;
  loading?: boolean;
  onPageChange: (page: number) => void;
  onPageSizeChange: (size: number) => void;
  onSearchChange: (q: string) => void;
}

export interface DataGridExportConfig<T> {
  fileNamePrefix?: string;
  sheetName?: string;
  subtitle?: string;
  fetchAllRows?: (searchQuery: string) => Promise<T[]>;
}

interface DataGridProps<T> {
  data: T[];
  columns: ColumnDef<T>[];
  keyExtractor: (item: T) => string;
  title?: string;
  subtitle?: string;
  actions?: React.ReactNode;
  onRowClick?: (item: T) => void;
  pageSizeOptions?: number[];
  searchPlaceholder?: string;
  serverSide?: ServerSidePagination;
  exportConfig?: DataGridExportConfig<T>;
}

export function DataGrid<T extends Record<string, any>>({
  data,
  columns,
  keyExtractor,
  title,
  subtitle,
  actions,
  onRowClick,
  pageSizeOptions = [25, 50, 100],
  searchPlaceholder = 'Search records...',
  serverSide,
  exportConfig,
}: DataGridProps<T>) {
  const [search, setSearch] = useState('');
  const [pageSize, setPageSize] = useState(pageSizeOptions[0]);
  const [currentPage, setCurrentPage] = useState(1);
  const [sortKey, setSortKey] = useState<string | null>(null);
  const [sortOrder, setSortOrder] = useState<'asc' | 'desc'>('asc');
  const [visibleColumns, setVisibleColumns] = useState<Record<string, boolean>>(() => {
    const init: Record<string, boolean> = {};
    columns.forEach((col, idx) => {
      init[col.header || String(idx)] = true;
    });
    return init;
  });
  const [showColToggle, setShowColToggle] = useState(false);
  const [showExportMenu, setShowExportMenu] = useState(false);
  const [exportingFormat, setExportingFormat] = useState<ExportFormat | null>(null);
  const [exportError, setExportError] = useState<string | null>(null);
  const exportMenuRef = useRef<HTMLDivElement | null>(null);
  const colMenuRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    const onDocClick = (e: MouseEvent) => {
      const target = e.target as Node;
      if (showExportMenu && exportMenuRef.current && !exportMenuRef.current.contains(target)) {
        setShowExportMenu(false);
      }
      if (showColToggle && colMenuRef.current && !colMenuRef.current.contains(target)) {
        setShowColToggle(false);
      }
    };
    document.addEventListener('mousedown', onDocClick);
    return () => document.removeEventListener('mousedown', onDocClick);
  }, [showExportMenu, showColToggle]);

  const effectiveSearch = serverSide ? serverSide.searchQuery : search;
  const effectivePageSize = serverSide ? serverSide.pageSize : pageSize;

  // Search filter with deep extraction and multi-term tokenized matching (client-side only)
  const filteredData = useMemo(() => {
    if (serverSide) return data;
    if (!search.trim()) return data;
    const terms = search.trim().toLowerCase().split(/\s+/).filter(Boolean);

    const extractStrings = (val: any): string[] => {
      if (val === null || val === undefined) return [];
      if (typeof val === 'string' || typeof val === 'number' || typeof val === 'boolean') {
        return [String(val).toLowerCase()];
      }
      if (Array.isArray(val)) {
        return val.flatMap(extractStrings);
      }
      if (typeof val === 'object') {
        return Object.values(val).flatMap(extractStrings);
      }
      return [];
    };

    return data.filter((item) => {
      const allText = extractStrings(item).join(' ');
      return terms.every((term) => allText.includes(term));
    });
  }, [data, search]);

  // Sort
  const sortedData = useMemo(() => {
    if (!sortKey) return filteredData;
    const sortCol = columns.find((col) => col.accessorKey === sortKey);
    return [...filteredData].sort((a, b) => {
      const valA = sortCol?.getValue ? sortCol.getValue(a) : a[sortKey];
      const valB = sortCol?.getValue ? sortCol.getValue(b) : b[sortKey];
      if (valA === valB) return 0;
      if (valA === undefined || valA === null) return 1;
      if (valB === undefined || valB === null) return -1;
      const res = valA < valB ? -1 : 1;
      return sortOrder === 'asc' ? res : -res;
    });
  }, [filteredData, sortKey, sortOrder, columns]);

  // Pagination with safePage clamp
  const totalCount = serverSide ? serverSide.totalItems : sortedData.length;
  const totalPages = Math.max(1, Math.ceil(totalCount / effectivePageSize));
  const safePage = Math.min(Math.max(1, serverSide ? serverSide.currentPage : currentPage), totalPages);
  const pagedData = useMemo(() => {
    if (serverSide) return sortedData;
    const start = (safePage - 1) * pageSize;
    return sortedData.slice(start, start + pageSize);
  }, [serverSide, sortedData, safePage, pageSize]);

  const handleSort = (key?: string) => {
    if (!key) return;
    if (sortKey === key) {
      if (sortOrder === 'asc') setSortOrder('desc');
      else {
        setSortKey(null);
        setSortOrder('asc');
      }
    } else {
      setSortKey(key);
      setSortOrder('asc');
    }
  };

  // Multi-format Export (CSV / Excel XLSX / PDF) respecting active filters, search, and visible columns
  const handleExport = async (format: ExportFormat) => {
    setShowExportMenu(false);
    setExportError(null);
    setExportingFormat(format);
    try {
      const activeCols = columns.filter((col, idx) => {
        if (col.exportable === false) return false;
        const headerLower = (col.header || '').trim().toLowerCase();
        if (col.exportable === undefined && (headerLower === 'action' || headerLower === 'actions')) {
          return false;
        }
        return visibleColumns[col.header || String(idx)] !== false;
      });
      const exportCols: ExportColumnDef<T>[] = activeCols.map((c) => ({
        header: c.header,
        align: c.align,
        getValue: (row: T) => {
          if (c.exportValue) return c.exportValue(row);
          if (c.getValue) return c.getValue(row);
          return c.accessorKey ? row[c.accessorKey as string] : '';
        },
      }));

      let rowsToExport = sortedData;
      if (exportConfig?.fetchAllRows) {
        const fetched = await exportConfig.fetchAllRows(effectiveSearch);
        if (Array.isArray(fetched)) {
          if (sortKey) {
            const sortCol = columns.find((col) => col.accessorKey === sortKey);
            rowsToExport = [...fetched].sort((a, b) => {
              const valA = sortCol?.getValue ? sortCol.getValue(a) : a[sortKey];
              const valB = sortCol?.getValue ? sortCol.getValue(b) : b[sortKey];
              if (valA === valB) return 0;
              if (valA === undefined || valA === null) return 1;
              if (valB === undefined || valB === null) return -1;
              const res = valA < valB ? -1 : 1;
              return sortOrder === 'asc' ? res : -res;
            });
          } else {
            rowsToExport = fetched;
          }
        }
      }

      const filePrefix = exportConfig?.fileNamePrefix || title || 'cims_export';
      const filterMeta = [
        exportConfig?.subtitle || '',
        effectiveSearch.trim() ? `Search: "${effectiveSearch.trim()}"` : '',
      ]
        .filter(Boolean)
        .join(' | ');

      if (format === 'CSV') {
        exportRowsAsCsv(rowsToExport, exportCols, filePrefix);
      } else if (format === 'XLSX') {
        exportRowsAsXlsx(rowsToExport, exportCols, filePrefix, exportConfig?.sheetName || title || 'Portfolio');
      } else {
        exportRowsAsPdf(rowsToExport, exportCols, title || 'Portfolio Export', filterMeta || undefined, filePrefix);
      }
    } catch (err: any) {
      const cleanMsg = String(err?.message || '').replace(/<[^>]*>/g, ' ').replace(/\s+/g, ' ').trim();
      setExportError(
        cleanMsg && !/Exception|ORA-|SQL|JDBC|HTTP \d{3}/i.test(cleanMsg)
          ? cleanMsg
          : `Unable to export ${format} file right now. Please try again.`
      );
    } finally {
      setExportingFormat(null);
    }
  };

  return (
    <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
      {/* Header bar */}
      <div className="p-4 border-b border-slate-200 bg-white flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div>
          {title && <h2 className="text-base font-bold text-[#00205B]">{title}</h2>}
          {subtitle && <p className="text-xs text-slate-500 mt-0.5">{subtitle}</p>}
        </div>
        <div className="flex items-center flex-wrap gap-2.5">
          {actions}
          <div className="relative">
            <Search className="w-4 h-4 absolute left-3 top-2.5 text-slate-400" />
            <input
              type="text"
              placeholder={searchPlaceholder}
              value={effectiveSearch}
              onChange={(e) => {
                if (serverSide) {
                  serverSide.onSearchChange(e.target.value);
                } else {
                  setSearch(e.target.value);
                  setCurrentPage(1);
                }
              }}
              className="pl-9 pr-8 py-1.5 text-xs bg-slate-50 border border-slate-200 rounded-lg focus:outline-none focus:bg-white focus:ring-1 focus:ring-[#D48806] focus:border-[#D48806] w-48 md:w-64 text-slate-800 transition-colors"
            />
            {effectiveSearch && (
              <button
                type="button"
                onClick={() => {
                  if (serverSide) {
                    serverSide.onSearchChange('');
                  } else {
                    setSearch('');
                    setCurrentPage(1);
                  }
                }}
                className="absolute right-2.5 top-2.5 text-slate-400 hover:text-slate-600 cursor-pointer"
                title="Clear search"
                aria-label="Clear search"
              >
                <X className="w-3.5 h-3.5" />
              </button>
            )}
          </div>

          {/* Columns Toggle */}
          <div className="relative" ref={colMenuRef}>
            <button
              type="button"
              onClick={() => {
                setShowColToggle(!showColToggle);
                setShowExportMenu(false);
              }}
              className="btn-secondary py-1.5 px-3 text-xs flex items-center gap-1.5 bg-white border border-slate-200 hover:bg-slate-50 text-slate-700 rounded-lg transition-colors font-medium shadow-2xs"
              title="Show/Hide Columns"
            >
              <SlidersHorizontal className="w-3.5 h-3.5 text-slate-500" />
              <span>Columns</span>
            </button>
            {showColToggle && (
              <div className="absolute right-0 mt-2 w-52 bg-white border border-slate-200 rounded-xl shadow-lg p-2.5 z-50 animate-in fade-in zoom-in-95 duration-100">
                <div className="text-xs font-bold text-slate-700 pb-1.5 border-b border-slate-100 mb-1.5 px-1">
                  Toggle Columns
                </div>
                <div className="max-h-60 overflow-y-auto space-y-0.5">
                  {columns.map((col, idx) => {
                    const key = col.header || String(idx);
                    return (
                      <label key={key} className="flex items-center gap-2 py-1.5 px-2 text-xs text-slate-700 cursor-pointer hover:bg-slate-50 rounded-lg transition-colors">
                        <input
                          type="checkbox"
                          checked={visibleColumns[key] ?? true}
                          onChange={(e) => setVisibleColumns({ ...visibleColumns, [key]: e.target.checked })}
                          className="rounded text-[#00205B] focus:ring-[#D48806]"
                        />
                        <span className="font-medium truncate">{col.header}</span>
                      </label>
                    );
                  })}
                </div>
              </div>
            )}
          </div>

          {/* Multi-Format Export Dropdown (CSV / Excel XLSX / PDF) */}
          <div className="relative" ref={exportMenuRef}>
            <button
              type="button"
              disabled={exportingFormat !== null}
              onClick={() => {
                setShowExportMenu((prev) => !prev);
                setShowColToggle(false);
              }}
              className="btn-secondary py-1.5 px-3 text-xs flex items-center gap-1.5 bg-white border border-slate-200 hover:bg-slate-50 text-slate-700 rounded-lg transition-colors font-medium shadow-2xs disabled:opacity-60 cursor-pointer"
              title="Export filtered data as CSV, Excel (.xlsx), or PDF"
            >
              <Download className="w-3.5 h-3.5 text-slate-500" />
              <span>{exportingFormat ? `Exporting ${exportingFormat}…` : 'Export'}</span>
              <ChevronDown className="w-3.5 h-3.5 text-slate-400" />
            </button>
            {showExportMenu && (
              <div className="absolute right-0 mt-2 w-48 bg-white border border-slate-200 rounded-xl shadow-lg p-1.5 z-50">
                <div className="px-2.5 py-1 text-[10px] font-bold uppercase tracking-wider text-slate-400 border-b border-slate-100 mb-1">
                  Export Format
                </div>
                <button
                  type="button"
                  onClick={() => handleExport('CSV')}
                  className="w-full text-left px-2.5 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50 rounded-lg flex items-center gap-2 cursor-pointer"
                >
                  <Download className="w-3.5 h-3.5 text-slate-600" />
                  <span>CSV (.csv)</span>
                </button>
                <button
                  type="button"
                  onClick={() => handleExport('XLSX')}
                  className="w-full text-left px-2.5 py-2 text-xs font-medium text-emerald-800 hover:bg-emerald-50 rounded-lg flex items-center gap-2 cursor-pointer"
                >
                  <FileSpreadsheet className="w-3.5 h-3.5 text-emerald-700" />
                  <span>Excel (.xlsx)</span>
                </button>
                <button
                  type="button"
                  onClick={() => handleExport('PDF')}
                  className="w-full text-left px-2.5 py-2 text-xs font-medium text-rose-800 hover:bg-rose-50 rounded-lg flex items-center gap-2 cursor-pointer"
                >
                  <FileText className="w-3.5 h-3.5 text-rose-700" />
                  <span>PDF (.pdf)</span>
                </button>
              </div>
            )}
          </div>
        </div>
      </div>
      {exportError && (
        <div className="px-4 py-2 bg-red-50 border-b border-red-200 text-xs text-red-700 flex items-center justify-between">
          <span>Export error: {exportError}</span>
          <button type="button" onClick={() => setExportError(null)} className="text-red-500 hover:text-red-700 font-bold">
            ✕
          </button>
        </div>
      )}

      {/* Grid Table */}
      <div className="overflow-x-auto">
        <table className="w-full text-left border-collapse text-[13px]">
          <thead className="sticky top-0 z-10">
            <tr className="bg-slate-50 border-b border-slate-200 text-slate-700 font-semibold text-xs select-none">
              {columns.map((col, idx) => {
                const key = col.header || String(idx);
                if (visibleColumns[key] === false) return null;
                const isSortable = col.sortable !== false && Boolean(col.accessorKey);
                const isSortedCol = isSortable && sortKey === col.accessorKey;
                const ariaSort = isSortedCol ? (sortOrder === 'asc' ? 'ascending' : 'descending') : (isSortable ? 'none' : undefined);
                return (
                  <th
                    key={key}
                    aria-sort={ariaSort}
                    title={isSortable && serverSide ? 'Sorts records on the current page only' : undefined}
                    onClick={() => isSortable && col.accessorKey && handleSort(col.accessorKey as string)}
                    className={`py-3 px-4 ${col.align === 'right' ? 'text-right' : col.align === 'center' ? 'text-center' : 'text-left'} ${isSortable ? 'cursor-pointer hover:bg-slate-100/80 transition-colors' : ''
                      }`}
                  >
                    <div className={`inline-flex items-center gap-1.5 ${col.align === 'right' ? 'justify-end' : ''}`}>
                      <span className="font-bold text-[#00205B]">{col.header}</span>
                      {isSortable && (
                        <ArrowUpDown className={`w-3 h-3 ${isSortedCol ? 'text-[#D48806] opacity-100' : 'text-slate-400 opacity-70'}`} />
                      )}
                    </div>
                  </th>
                );
              })}
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 bg-white">
            {pagedData.length === 0 ? (
              <tr>
                <td colSpan={columns.length} className="text-center py-12 text-slate-400 text-xs font-medium">
                  No records found matching criteria.
                </td>
              </tr>
            ) : (
              pagedData.map((row) => (
                <tr
                  key={keyExtractor(row)}
                  onClick={() => onRowClick && onRowClick(row)}
                  className={`hover:bg-slate-50/80 transition-colors ${onRowClick ? 'cursor-pointer' : ''}`}
                >
                  {columns.map((col, idx) => {
                    const key = col.header || String(idx);
                    if (visibleColumns[key] === false) return null;
                    return (
                      <td
                        key={key}
                        className={`py-3 px-4 text-slate-700 ${col.align === 'right' ? 'text-right tabular-nums' : col.align === 'center' ? 'text-center' : 'text-left'}`}
                      >
                        {col.cell ? col.cell(row) : (col.accessorKey ? row[col.accessorKey as string] : '')}
                      </td>
                    );
                  })}
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>

      {/* Pagination Footer */}
      <div className="p-3 border-t border-slate-200 bg-white flex flex-col sm:flex-row items-center justify-between gap-2 text-xs text-slate-500">
        <div>
          Showing <span className="font-bold text-slate-800 tabular-nums">{totalCount > 0 ? (safePage - 1) * effectivePageSize + 1 : 0}</span> to{' '}
          <span className="font-bold text-slate-800 tabular-nums">{Math.min(safePage * effectivePageSize, totalCount)}</span> of{' '}
          <span className="font-bold text-slate-800 tabular-nums">{totalCount.toLocaleString()}</span> entries
          {serverSide && sortKey && (
            <span className="ml-2 px-1.5 py-0.5 rounded bg-amber-50 text-amber-800 border border-amber-200 text-[10px] font-semibold">
              Sorted on current page only
            </span>
          )}
          {serverSide?.loading && <span className="ml-2 text-[#00205B] font-medium">Loading...</span>}
        </div>

        <div className="flex items-center gap-4">
          <div className="flex items-center gap-1.5">
            <span>Rows:</span>
            <select
              aria-label="Rows per page"
              value={effectivePageSize}
              onChange={(e) => {
                const newSize = Number(e.target.value);
                if (serverSide) {
                  serverSide.onPageSizeChange(newSize);
                } else {
                  setPageSize(newSize);
                  setCurrentPage(1);
                }
              }}
              className="bg-slate-50 border border-slate-200 rounded-lg px-2 py-1 text-xs text-slate-700 focus:outline-none focus:ring-1 focus:ring-[#D48806]"
            >
              {pageSizeOptions.map((opt) => (
                <option key={opt} value={opt}>
                  {opt}
                </option>
              ))}
            </select>
          </div>

          <div className="flex items-center gap-1">
            <button
              type="button"
              aria-label="Previous page"
              onClick={() => {
                const prev = Math.max(1, safePage - 1);
                if (serverSide) serverSide.onPageChange(prev);
                else setCurrentPage(prev);
              }}
              disabled={safePage === 1}
              className="p-1 rounded-lg border border-slate-200 bg-white text-slate-700 disabled:opacity-40 disabled:cursor-not-allowed hover:bg-slate-50 transition-colors"
            >
              <ChevronLeft className="w-4 h-4" />
            </button>
            <span className="px-2 font-bold text-[#00205B] tabular-nums">
              {safePage.toLocaleString()} / {totalPages.toLocaleString()}
            </span>
            <button
              type="button"
              aria-label="Next page"
              onClick={() => {
                const next = Math.min(totalPages, safePage + 1);
                if (serverSide) serverSide.onPageChange(next);
                else setCurrentPage(next);
              }}
              disabled={safePage === totalPages}
              className="p-1 rounded-lg border border-slate-200 bg-white text-slate-700 disabled:opacity-40 disabled:cursor-not-allowed hover:bg-slate-50 transition-colors"
            >
              <ChevronRight className="w-4 h-4" />
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
