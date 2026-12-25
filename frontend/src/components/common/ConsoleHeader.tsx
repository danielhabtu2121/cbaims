import React from 'react';

export interface ConsoleHeaderProps {
  icon: React.ElementType;
  group: string;
  section?: string;
  title: string;
  count?: number;
  description?: string;
  rightContent?: React.ReactNode;
  className?: string;
}

/**
 * Unified white enterprise header card matching the Admin Console design language:
 * obsidian icon badge (#0B1220 / #D48806), subtle breadcrumb kicker, crisp title, and right-aligned actions/tabs.
 */
export const ConsoleHeader: React.FC<ConsoleHeaderProps> = ({
  icon: Icon,
  group,
  section,
  title,
  count,
  description,
  rightContent,
  className = '',
}) => {
  return (
    <div className={`bg-white rounded-xl border border-slate-200/90 shadow-xs overflow-hidden ${className}`}>
      <div className="px-5 py-4 flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div className="flex items-start gap-3.5 min-w-0">
          <div className="w-10 h-10 rounded-xl bg-[#0B1220] text-[#D48806] flex items-center justify-center shrink-0 shadow-xs">
            <Icon className="w-5 h-5" />
          </div>
          <div className="min-w-0">
            <div className="flex items-center gap-2 text-[11px] font-semibold uppercase tracking-wider text-slate-500">
              <span>{group}</span>
              {section && (
                <>
                  <span className="text-slate-300">/</span>
                  <span className="text-[#00205B]">{section}</span>
                </>
              )}
            </div>
            <div className="flex items-center gap-2.5 mt-0.5 flex-wrap">
              <h1 className="text-lg font-extrabold text-slate-900 tracking-tight">
                {title}
              </h1>
              {count !== undefined && (
                <span className="px-2 py-0.5 rounded-full text-[11px] font-bold bg-slate-100 text-slate-700 border border-slate-200 tabular-nums">
                  {count.toLocaleString()}
                </span>
              )}
            </div>
            {description && (
              <p className="text-xs text-slate-500 mt-0.5">
                {description}
              </p>
            )}
          </div>
        </div>
        {rightContent && (
          <div className="flex items-center gap-2 flex-wrap shrink-0">
            {rightContent}
          </div>
        )}
      </div>
    </div>
  );
};
