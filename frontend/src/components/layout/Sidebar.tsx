import React from 'react';
import {
  LayoutDashboard,
  Users,
  CreditCard,
  Building2,
  FileCheck,
  CheckSquare,
  UserCheck,
  FolderOpen,
  BarChart3,
  Bell,
  Settings,
  History,
  Cpu,
  ChevronLeft,
  ChevronRight,
  Shield,
  GitMerge,
  Network,
  Layers,
  Grid,
  Sliders,
  Calendar,
  Mail,
  Clock,
  FileText,
  Database,
  Activity,
  Gauge,
} from 'lucide-react';
import { RolePermission } from '../../types';
import { findScreenPermission } from '../../auth/session';
import type { AdminTabId } from '../admin/AdminPortal';

export type NavPageId =
  | 'dashboard'
  | 'customers'
  | 'facilities'
  | 'collateral'
  | 'insurance'
  | 'approvals'
  | 'access-approvals'
  | 'exceptions'
  | 'documents'
  | 'reports'
  | 'notifications'
  | 'admin'
  | 'audit'
  | 'cbs-sim';

interface NavItemDef {
  id: NavPageId;
  label: string;
  icon: React.ElementType;
  section: string;
  permissionScreen: string;
  badgeCount?: number;
}

interface AdminNavItemDef {
  id: string;
  label: string;
  icon: React.ElementType;
  section: string;
  page: NavPageId;
  adminTab?: AdminTabId;
}

interface SidebarProps {
  activePage: NavPageId;
  onNavigate: (page: NavPageId) => void;
  userRole: string;
  isAdmin?: boolean;
  permissions?: RolePermission[];
  pendingApprovalCount?: number;
  openExceptionCount?: number;
  collapsed: boolean;
  onToggleCollapse: () => void;
  activeAdminTab?: AdminTabId;
  onSelectAdminTab?: (tab: AdminTabId) => void;
}

export const Sidebar: React.FC<SidebarProps> = ({
  activePage,
  onNavigate,
  userRole,
  isAdmin = false,
  permissions,
  pendingApprovalCount = 0,
  openExceptionCount = 0,
  collapsed,
  onToggleCollapse,
  activeAdminTab = 'overview',
  onSelectAdminTab,
}) => {
  const isSysAdminConsole = isAdmin && /\bSYSADMIN\b/i.test(userRole || '');

  // Dedicated enterprise Admin Console sidebar (no customer/loan/collateral/policy portfolios)
  if (isSysAdminConsole) {
    const adminNavItems: AdminNavItemDef[] = [
      { id: 'overview', label: 'Control Center', icon: Gauge, section: 'Overview', page: 'admin', adminTab: 'overview' },
      { id: 'runtime', label: 'Runtime Config', icon: Activity, section: 'Overview', page: 'admin', adminTab: 'runtime' },

      { id: 'users', label: 'Users & Roles', icon: Users, section: 'Identity & Access', page: 'admin', adminTab: 'users' },
      { id: 'access-requests', label: 'Access Requests', icon: UserCheck, section: 'Identity & Access', page: 'admin', adminTab: 'access-requests' },
      { id: 'org-authorities', label: 'Approval Authorities', icon: Shield, section: 'Identity & Access', page: 'admin', adminTab: 'org-authorities' },
      { id: 'permissions', label: 'Role Permissions', icon: Shield, section: 'Identity & Access', page: 'admin', adminTab: 'permissions' },

      { id: 'org-hierarchy', label: 'Districts & Areas', icon: Network, section: 'Organization', page: 'admin', adminTab: 'org-hierarchy' },
      { id: 'branches', label: 'Branch Hierarchy', icon: Building2, section: 'Organization', page: 'admin', adminTab: 'branches' },
      { id: 'segments', label: 'Business Segments', icon: Layers, section: 'Organization', page: 'admin', adminTab: 'segments' },
      { id: 'portfolio-matrix', label: 'Portfolio Matrix', icon: Grid, section: 'Organization', page: 'admin', adminTab: 'portfolio-matrix' },

      { id: 'approval-configs', label: 'Approval Workflows', icon: GitMerge, section: 'Rules & Workflows', page: 'admin', adminTab: 'approval-configs' },
      { id: 'taxonomy', label: 'Collateral Taxonomy', icon: Layers, section: 'Rules & Workflows', page: 'admin', adminTab: 'taxonomy' },
      { id: 'doc-rules', label: 'Document Rules', icon: FileText, section: 'Rules & Workflows', page: 'admin', adminTab: 'doc-rules' },
      { id: 'coverage-rules', label: 'Coverage Rules', icon: FileCheck, section: 'Rules & Workflows', page: 'admin', adminTab: 'coverage-rules' },
      { id: 'insurers', label: 'Approved Insurers', icon: Shield, section: 'Rules & Workflows', page: 'admin', adminTab: 'insurers' },

      { id: 'reminders', label: 'Reminder Schedules', icon: Clock, section: 'Communications', page: 'admin', adminTab: 'reminders' },
      { id: 'templates', label: 'Email Templates', icon: Mail, section: 'Communications', page: 'admin', adminTab: 'templates' },
      { id: 'notifications', label: 'Notifications', icon: Bell, section: 'Communications', page: 'notifications' },

      { id: 'cbs-sim', label: 'CBS Sync & Console', icon: Cpu, section: 'Integration & System', page: 'cbs-sim' },
      { id: 'cbs-mappings', label: 'CBS Mappings', icon: Database, section: 'Integration & System', page: 'admin', adminTab: 'cbs-mappings' },
      { id: 'parameters', label: 'System Parameters', icon: Sliders, section: 'Integration & System', page: 'admin', adminTab: 'parameters' },
      { id: 'holidays', label: 'Holiday Calendar', icon: Calendar, section: 'Integration & System', page: 'admin', adminTab: 'holidays' },
      { id: 'audit', label: 'Audit Trail', icon: History, section: 'Integration & System', page: 'audit' },
    ];

    const adminSections = Array.from(new Set(adminNavItems.map((i) => i.section)));

    return (
      <aside
        className={`h-full flex flex-col justify-between shrink-0 select-none bg-[#0B1220] text-slate-100 border-r border-slate-800/90 transition-all duration-200 z-30 shadow-lg ${
          collapsed ? 'w-16' : 'w-64'
        }`}
      >
        {/* Admin Brand Header */}
        <div className="h-14 flex items-center px-3.5 border-b border-slate-800/90 bg-[#070C16] shrink-0">
          <div className="flex items-center gap-2.5 min-w-0">
            <div className="w-8 h-8 rounded-lg bg-white p-1 flex items-center justify-center shrink-0 shadow-xs">
              <img src="/dashen-logo.png" alt="Dashen Bank Logo" className="w-full h-full object-contain" />
            </div>
            {!collapsed && (
              <div className="min-w-0">
                <span className="text-[12px] font-extrabold tracking-wider text-white uppercase block leading-tight">
                  DASHEN BANK
                </span>
                <span className="text-[10px] text-[#F59E0B] font-bold tracking-widest uppercase block truncate">
                  ADMIN CONSOLE
                </span>
              </div>
            )}
          </div>
        </div>

        {/* Grouped Admin Navigation */}
        <div className="flex-1 overflow-y-auto overflow-x-hidden custom-scrollbar-dark py-3 px-2.5 space-y-4">
          {adminSections.map((sec) => {
            const items = adminNavItems.filter((i) => i.section === sec);
            return (
              <div key={sec} className="space-y-0.5">
                {!collapsed && (
                  <div className="text-[10px] font-bold uppercase tracking-wider text-slate-400 px-2.5 pb-1 select-none">
                    {sec}
                  </div>
                )}
                {items.map((item) => {
                  const Icon = item.icon;
                  const isActive = item.adminTab
                    ? activePage === 'admin' && activeAdminTab === item.adminTab
                    : activePage === item.page;
                  return (
                    <button
                      key={item.id}
                      onClick={() => {
                        if (item.adminTab && onSelectAdminTab) {
                          onSelectAdminTab(item.adminTab);
                        }
                        onNavigate(item.page);
                      }}
                      className={`w-full flex items-center gap-2.5 py-2 px-2.5 rounded-lg text-[12.5px] font-medium transition-all group cursor-pointer ${
                        isActive
                          ? 'bg-slate-800/95 text-white font-semibold border-l-2 border-[#D48806] shadow-xs'
                          : 'text-slate-300 hover:bg-slate-800/50 hover:text-white border-l-2 border-transparent'
                      } ${collapsed ? 'justify-center px-0' : ''}`}
                      title={collapsed ? item.label : undefined}
                    >
                      <Icon
                        className={`w-4 h-4 shrink-0 transition-colors ${
                          isActive ? 'text-[#F59E0B]' : 'text-slate-400 group-hover:text-slate-200'
                        }`}
                      />
                      {!collapsed && <span className="truncate tracking-tight">{item.label}</span>}
                    </button>
                  );
                })}
              </div>
            );
          })}
        </div>

        {/* Footer */}
        <div className="shrink-0 p-2.5 border-t border-slate-800/90 bg-[#070C16] flex items-center justify-between">
          {!collapsed && (
            <div className="flex items-center gap-2 text-[10.5px] text-slate-400 font-medium pl-1">
              <span className="w-2 h-2 rounded-full bg-emerald-400 inline-block" />
              <span>Admin Mode Active</span>
            </div>
          )}
          <button
            onClick={onToggleCollapse}
            className={`flex items-center gap-1.5 text-slate-400 hover:text-white hover:bg-slate-800 rounded-md p-1.5 transition-colors text-xs cursor-pointer ${
              collapsed ? 'w-full justify-center' : ''
            }`}
            title={collapsed ? 'Expand Sidebar' : 'Collapse Sidebar'}
            aria-label={collapsed ? 'Expand Sidebar' : 'Collapse Sidebar'}
          >
            {collapsed ? <ChevronRight className="w-4 h-4" /> : <ChevronLeft className="w-4 h-4" />}
            {!collapsed && <span className="text-[11px] font-medium">Collapse</span>}
          </button>
        </div>
      </aside>
    );
  }

  // Navigation comes exclusively from the backend role/screen permission matrix.
  // The Administration module additionally requires the backend-authoritative isAdmin flag.
  const isAccessApprover = /\b(SYSADMIN|DISTDIR|BRMGR|HODEPT)\b/i.test(userRole || '');

  const navItems: NavItemDef[] = [
    { id: 'dashboard', label: 'My Dashboard', icon: LayoutDashboard, section: 'Core', permissionScreen: 'Dashboard' },
    { id: 'customers', label: 'Customers', icon: Users, section: 'Portfolios', permissionScreen: 'Customers' },
    { id: 'facilities', label: 'Facilities / Loans', icon: CreditCard, section: 'Portfolios', permissionScreen: 'Facilities' },
    { id: 'collateral', label: 'Collateral', icon: Building2, section: 'Portfolios', permissionScreen: 'Collateral' },
    { id: 'insurance', label: 'Insurance Policies', icon: FileCheck, section: 'Portfolios', permissionScreen: 'Insurance' },
    {
      id: 'approvals',
      label: 'Workflow Approvals',
      icon: CheckSquare,
      section: 'Governance',
      permissionScreen: 'Approvals',
      badgeCount: pendingApprovalCount,
    },
    ...(isAccessApprover
      ? [{
          id: 'access-approvals' as NavPageId,
          label: 'Access Approvals',
          icon: UserCheck,
          section: 'Governance',
          permissionScreen: 'Dashboard',
        }]
      : []),
    { id: 'documents', label: 'Documents (DMS)', icon: FolderOpen, section: 'Governance', permissionScreen: 'Documents' },
    { id: 'reports', label: 'Reports', icon: BarChart3, section: 'Analytics', permissionScreen: 'Reports' },
    { id: 'audit', label: 'Audit Trail', icon: History, section: 'Analytics', permissionScreen: 'Audit Trail' },
    { id: 'notifications', label: 'Notifications', icon: Bell, section: 'System', permissionScreen: 'Notifications' },
    { id: 'admin', label: 'Administration', icon: Settings, section: 'System', permissionScreen: 'Administration' },
    { id: 'cbs-sim', label: 'CBS Simulator', icon: Cpu, section: 'System', permissionScreen: 'CBS Simulator' },
  ];

  const isPageAllowed = (item: NavItemDef): boolean => {
    if (item.id === 'admin' && !isAdmin) return false;
    const permission = findScreenPermission(permissions || [], userRole, item.permissionScreen);
    return permission ? permission.canView : item.id === 'dashboard';
  };

  const visibleItems = navItems.filter(isPageAllowed);
  const sections = Array.from(new Set(visibleItems.map((i) => i.section)));

  return (
    <aside
      className={`h-full flex flex-col justify-between shrink-0 select-none bg-[#00205B] text-white border-r border-[#143666] transition-all duration-200 z-30 shadow-md ${
        collapsed ? 'w-16' : 'w-60'
      }`}
    >
      {/* Brand Header */}
      <div className="h-14 flex items-center px-3.5 border-b border-[#143666] bg-[#07152B]/80 shrink-0">
        <div className="flex items-center gap-2.5 min-w-0">
          <div className="w-8 h-8 rounded-lg bg-white p-1 flex items-center justify-center shrink-0 shadow-xs">
            <img src="/dashen-logo.png" alt="Dashen Bank Logo" className="w-full h-full object-contain" />
          </div>
          {!collapsed && (
            <div className="min-w-0">
              <span className="text-[12px] font-extrabold tracking-wider text-white uppercase block leading-tight">
                DASHEN BANK
              </span>
              <span className="text-[10px] text-[#D48806] font-semibold tracking-tight block truncate">
                CBAIMS ENTERPRISE
              </span>
            </div>
          )}
        </div>
      </div>

      {/* Scrollable Navigation Item List */}
      <div className="flex-1 overflow-y-auto overflow-x-hidden custom-scrollbar-dark py-3 px-2 space-y-4">
        {sections.map((sec) => {
          const itemsInSection = visibleItems.filter((i) => i.section === sec);
          return (
            <div key={sec} className="space-y-1">
              {!collapsed && (
                <div className="text-[10px] font-bold uppercase tracking-wider text-blue-200/90 px-2.5 py-1 select-none">
                  {sec}
                </div>
              )}
              <div className="space-y-0.5">
                {itemsInSection.map((item) => {
                  const Icon = item.icon;
                  const isActive = activePage === item.id;
                  return (
                    <button
                      key={item.id}
                      onClick={() => onNavigate(item.id)}
                      className={`w-full flex items-center justify-between py-2 px-2.5 rounded-lg text-xs font-semibold transition-all group ${
                        isActive
                          ? 'bg-white/15 text-white font-bold border-l-3 border-[#D48806] shadow-xs'
                          : 'text-blue-100 hover:bg-white/10 hover:text-white border-l-3 border-transparent'
                      } ${collapsed ? 'justify-center px-0' : ''}`}
                      title={collapsed ? item.label : undefined}
                    >
                      <div className="flex items-center gap-2.5 min-w-0">
                        <Icon
                          className={`w-4 h-4 shrink-0 transition-colors ${
                            isActive ? 'text-[#D48806]' : 'text-blue-200 group-hover:text-white'
                          }`}
                        />
                        {!collapsed && (
                          <span className="truncate text-[12.5px] tracking-tight">{item.label}</span>
                        )}
                      </div>

                      {!collapsed && item.badgeCount !== undefined && item.badgeCount > 0 && (
                        <span
                          className={`text-[10px] font-mono font-bold px-1.5 py-0.2 rounded-full shrink-0 ml-1 shadow-xs ${
                            item.id === 'exceptions'
                              ? 'bg-red-500 text-white'
                              : 'bg-[#D48806] text-white'
                          }`}
                        >
                          {item.badgeCount}
                        </span>
                      )}
                    </button>
                  );
                })}
              </div>
            </div>
          );
        })}
      </div>

      {/* Pinned Collapse Toggle Footer */}
      <div className="shrink-0 p-2.5 border-t border-[#143666] bg-[#07152B]/90 flex items-center justify-between">
        {!collapsed && (
          <div className="flex items-center gap-2 text-[11px] text-blue-200/70 font-medium pl-1">
            <span className="w-2 h-2 rounded-full bg-emerald-400 inline-block animate-pulse" />
            <span className="text-[10.5px]">Production Online</span>
          </div>
        )}
        <button
          onClick={onToggleCollapse}
          className={`flex items-center gap-1.5 text-blue-200/80 hover:text-white hover:bg-[#143666] rounded-md p-1.5 transition-colors text-xs ${
            collapsed ? 'w-full justify-center' : ''
          }`}
          title={collapsed ? 'Expand Sidebar' : 'Collapse Sidebar'}
          aria-label={collapsed ? 'Expand Sidebar' : 'Collapse Sidebar'}
        >
          {collapsed ? <ChevronRight className="w-4 h-4" /> : <ChevronLeft className="w-4 h-4" />}
          {!collapsed && <span className="text-[11px] font-medium">Collapse</span>}
        </button>
      </div>
    </aside>
  );
};
