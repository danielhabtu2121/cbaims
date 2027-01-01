import React from 'react';
import { Lock } from 'lucide-react';
import { Branch, BusinessSegment, OrganizationalUnit } from '../../types';

export const ALL_ROLES = [
  'EXEC', 'SYSADMIN', 'SRMGMT', 'HODEPT', 'DISTDIR', 'BRMGR',
  'RM', 'RO', 'MGRCOLLDOC', 'COLLDOCOFF',
  'COMPLIANCE', 'RISK', 'AUDITOR', 'RDONLY',
];

export const ROLE_LABELS: Record<string, string> = {
  EXEC: 'EXEC — Executive Management (Head Office)',
  SYSADMIN: 'SYSADMIN — System Administrator',
  SRMGMT: 'SRMGMT — Senior Management (District Level)',
  HODEPT: 'HODEPT — Head Office Department',
  DISTDIR: 'DISTDIR — Director (District / Corporate Sector / Corporate Center)',
  BRMGR: 'BRMGR — Branch Manager (Branch Level)',
  RM: 'RM — Relationship Manager (Checker)',
  RO: 'RO — Relationship Officer (Maker)',
  MGRCOLLDOC: 'MGRCOLLDOC — Collateral Documentation Manager',
  COLLDOCOFF: 'COLLDOCOFF — Collateral Documentation Officer',
  COMPLIANCE: 'COMPLIANCE — Compliance Officer',
  RISK: 'RISK — Risk Officer',
  AUDITOR: 'AUDITOR — Internal Auditor',
  RDONLY: 'RDONLY — Read-Only Inspector',
};

export type UserFormMode = 'ADMIN' | 'ONBOARDING' | 'APPROVAL_REVIEW';

export interface UserFormFieldsProps {
  mode: UserFormMode;
  value: any;
  onChange: (nextValue: any) => void;
  branches: Branch[];
  districts?: any[];
  orgUnits: OrganizationalUnit[];
  segments: BusinessSegment[];
  justification?: string;
  onJustificationChange?: (value: string) => void;
}

export function validateUserFormFields(
  value: any,
  mode: UserFormMode,
  justification?: string
): string | null {
  if (!value?.username || !String(value.username).trim()) {
    return 'Username is mandatory.';
  }
  if (mode === 'ADMIN' && value.password && String(value.password).trim()) {
    const pwd = String(value.password).trim();
    if (pwd.length < 8 || !/[A-Z]/.test(pwd) || !/[0-9]/.test(pwd) || !/[^A-Za-z0-9]/.test(pwd)) {
      return 'Password must be at least 8 characters long and contain at least one uppercase letter, one digit, and one special character.';
    }
  }
  const roleUp = (value.role || 'RO').toUpperCase();
  if (['RO', 'RM'].includes(roleUp) && value.branch === 'Head Office' && !value.processingCenter) {
    return 'Head Office RO/RM assignments require selecting a Corporate Sector or IFB Corporate Banking.';
  }
  if (mode === 'ONBOARDING' && (!justification || !justification.trim())) {
    return 'Access-request justification is mandatory.';
  }
  return null;
}

export function buildNormalizedUserPayload(
  editingUser: any,
  branches: Branch[],
  districts: any[],
  orgUnits: OrganizationalUnit[],
  segments: BusinessSegment[],
  mode: UserFormMode
): any {
  const roleUpper = (editingUser.role || 'RO').toUpperCase();
  const isBankWideOrDistrict = ['EXEC', 'SRMGMT', 'SYSADMIN', 'AUDITOR', 'RISK', 'COMPLIANCE', 'RDONLY', 'HODEPT', 'DISTDIR'].includes(roleUpper);
  const districtOptions = Array.from(new Set([
    ...districts.map((d: any) => d.districtName).filter(Boolean),
    ...orgUnits.filter((o) => o.unitType === 'DISTRICT').map((o) => o.name),
    ...branches.filter((b) => b.type === 'DistrictOffice').map((b) => b.name),
    ...branches.map((b) => b.parentDistrictId || b.canonicalDistrictId).filter(Boolean) as string[],
  ])).filter(Boolean);

  const primarySegment = editingUser.segment || (segments[0]?.name || 'Corporate Banking');
  const chosenBranchObj = branches.find((b) => b.name === editingUser.branch || b.code === editingUser.branch || b.id === editingUser.branchId);
  const isCorpCenterBr = Boolean(
    chosenBranchObj && (chosenBranchObj.parentDistrictId === 'org-corp-center' || chosenBranchObj.canonicalDistrictId === 'org-corp-center')
  );
  const isCorpSeg = primarySegment.toUpperCase().includes('CORPORATE');
  const resolvedCpc = (['RO', 'RM'].includes(roleUpper) && isCorpCenterBr && isCorpSeg)
    ? 'CORPORATE_CENTER'
    : (['RO', 'RM', 'DISTDIR'].includes(roleUpper) ? (editingUser.processingCenter || '') : '');
  const finalSegment = resolvedCpc ? 'Corporate Banking' : primarySegment;
  const keepCenterBranch = ['RO', 'RM'].includes(roleUpper) && isCorpCenterBr;
  const finalBranch = keepCenterBranch
    ? (chosenBranchObj?.name || editingUser.branch)
    : ((isBankWideOrDistrict || resolvedCpc) ? 'Head Office' : (chosenBranchObj?.name || editingUser.branch || branches.find((b) => b.type !== 'DistrictOffice')?.name || branches[0]?.name || 'Main Branch'));
  const finalDistrict = (!resolvedCpc && (roleUpper === 'DISTDIR' || roleUpper === 'SRMGMT'))
    ? (editingUser.district || districtOptions[0] || '')
    : '';
  const matchedDistrictUnit = finalDistrict
    ? orgUnits.find((o) => o.unitType === 'DISTRICT' && (o.name === finalDistrict || o.code === finalDistrict || o.id === finalDistrict))
    : undefined;

  const base: any = {
    ...editingUser,
    fullName: editingUser.fullName || editingUser.name || editingUser.username,
    branch: finalBranch,
    branchId: keepCenterBranch || (!isBankWideOrDistrict && !resolvedCpc) ? (chosenBranchObj?.id || editingUser.branchId || null) : null,
    district: finalDistrict,
    districtId: matchedDistrictUnit?.id || editingUser.districtId || null,
    processingCenter: resolvedCpc || null,
    segment: finalSegment,
    bankingType: resolvedCpc === 'IFB_CORPORATE' ? 'IFB' : (editingUser.bankingType || 'ALL').toUpperCase(),
    segmentIds: resolvedCpc
      ? finalSegment
      : (Array.isArray(editingUser.segmentIds)
          ? editingUser.segmentIds.join(',')
          : (editingUser.segmentIds || finalSegment)),
  };

  if (mode === 'ONBOARDING') {
    delete base.password;
    delete base.active;
  }
  return base;
}

export const UserFormFields: React.FC<UserFormFieldsProps> = ({
  mode,
  value: editingUser,
  onChange: setEditingUser,
  branches,
  districts = [],
  orgUnits,
  segments,
  justification = '',
  onJustificationChange,
}) => {
  const isIdentityLocked = mode === 'ONBOARDING' || mode === 'APPROVAL_REVIEW';

  return (
    <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 text-xs">
      <div>
        <label className="font-semibold text-[#5B6472] block mb-1 flex items-center gap-1">
          <span>Username *</span>
          {isIdentityLocked && <Lock className="w-3 h-3 text-slate-400" />}
        </label>
        <input
          type="text"
          value={editingUser.username || ''}
          readOnly={isIdentityLocked}
          onChange={(e) => {
            if (!isIdentityLocked) setEditingUser({ ...editingUser, username: e.target.value });
          }}
          placeholder="e.g. abebe.bikila"
          className={`input-field w-full font-mono font-semibold ${isIdentityLocked ? 'bg-slate-100 text-slate-600 cursor-not-allowed' : ''}`}
        />
      </div>
      <div>
        <label className="font-semibold text-[#5B6472] block mb-1 flex items-center gap-1">
          <span>Full Name *</span>
          {isIdentityLocked && <Lock className="w-3 h-3 text-slate-400" />}
        </label>
        <input
          type="text"
          value={editingUser.name || editingUser.fullName || ''}
          readOnly={isIdentityLocked}
          onChange={(e) => {
            if (!isIdentityLocked) setEditingUser({ ...editingUser, name: e.target.value, fullName: e.target.value });
          }}
          placeholder="e.g. Abebe Bikila"
          className={`input-field w-full ${isIdentityLocked ? 'bg-slate-100 text-slate-600 cursor-not-allowed' : ''}`}
        />
      </div>
      <div>
        <label className="font-semibold text-[#5B6472] block mb-1">Role Persona *</label>
        <select
          value={editingUser.role || 'RO'}
          onChange={(e) => {
            const nextRole = e.target.value;
            const upper = nextRole.toUpperCase();
            const isBankWide = ['EXEC', 'SYSADMIN', 'AUDITOR', 'RISK', 'COMPLIANCE', 'RDONLY', 'HODEPT'].includes(upper);
            const isDistrict = upper === 'DISTDIR' || upper === 'SRMGMT';
            const opBranches = branches.filter((b) => b.type !== 'DistrictOffice' && b.name !== 'Head Office');
            const distNames = Array.from(new Set([
              ...districts.map((d: any) => d.districtName).filter(Boolean),
              ...orgUnits.filter((o) => o.unitType === 'DISTRICT').map((o) => o.name),
              ...branches.filter((b) => b.type === 'DistrictOffice').map((b) => b.name),
              ...branches.map((b) => b.parentDistrictId || b.canonicalDistrictId).filter(Boolean) as string[],
            ]));
            setEditingUser({
              ...editingUser,
              role: nextRole,
              processingCenter: isDistrict || ['RO', 'RM'].includes(upper) ? editingUser.processingCenter : '',
              branch: isBankWide || isDistrict ? 'Head Office' : (editingUser.branch && editingUser.branch !== 'Head Office' ? editingUser.branch : (opBranches[0]?.name || branches[0]?.name || 'Main Branch')),
              district: isDistrict ? (editingUser.district || distNames[0] || '') : '',
            });
          }}
          className="input-field w-full font-bold text-[#00205B]"
        >
          {ALL_ROLES.map((r) => (
            <option key={r} value={r}>{ROLE_LABELS[r] || r}</option>
          ))}
        </select>
      </div>
      <div>
        <label className="font-semibold text-[#5B6472] block mb-1">Phone Number</label>
        <input
          type="text"
          value={editingUser.phone || ''}
          onChange={(e) => setEditingUser({ ...editingUser, phone: e.target.value })}
          placeholder="e.g. +251 91 123 4567"
          className="input-field w-full"
        />
      </div>
      <div>
        <label className="font-semibold text-[#5B6472] block mb-1 flex items-center gap-1">
          <span>Email Address</span>
          {isIdentityLocked && <Lock className="w-3 h-3 text-slate-400" />}
        </label>
        <input
          type="email"
          value={editingUser.email || ''}
          readOnly={isIdentityLocked}
          onChange={(e) => {
            if (!isIdentityLocked) setEditingUser({ ...editingUser, email: e.target.value });
          }}
          placeholder="e.g. user@bank.et"
          className={`input-field w-full ${isIdentityLocked ? 'bg-slate-100 text-slate-600 cursor-not-allowed' : ''}`}
        />
      </div>
      {(() => {
        const roleUpper = (editingUser.role || 'RO').toUpperCase();
        const isBankWideRole = ['EXEC', 'SYSADMIN', 'AUDITOR', 'RISK', 'COMPLIANCE', 'RDONLY'].includes(roleUpper);
        const isHoDeptRole = roleUpper === 'HODEPT';
        const isDistrictRole = roleUpper === 'DISTDIR' || roleUpper === 'SRMGMT';

        if (isDistrictRole) {
          const districtOptions = Array.from(new Set([
            ...districts.map((d: any) => d.districtName).filter(Boolean),
            ...orgUnits.filter((o) => o.unitType === 'DISTRICT').map((o) => o.name),
            ...branches.filter((b) => b.type === 'DistrictOffice').map((b) => b.name),
            ...branches.map((b) => b.parentDistrictId || b.canonicalDistrictId).filter(Boolean) as string[],
          ])).filter(Boolean);
          const cpcCodes = ['DMTS', 'MFG_AGR', 'INTL_TRADE', 'INSTITUTIONAL', 'CORPORATE_CENTER', 'IFB_CORPORATE'];
          const activeCpc = editingUser.processingCenter && cpcCodes.includes(editingUser.processingCenter)
            ? editingUser.processingCenter
            : '';
          const combinedValue = activeCpc ? `CPC:${activeCpc}` : (editingUser.district || districtOptions[0] || '');
          return (
            <div>
              <label className="font-semibold text-[#5B6472] block mb-1">
                {roleUpper === 'DISTDIR' ? 'Assigned District / Corporate Sector / Center *' : 'Assigned District *'}
              </label>
              <select
                value={combinedValue}
                onChange={(e) => {
                  const val = e.target.value;
                  if (val.startsWith('CPC:')) {
                    const code = val.slice(4);
                    setEditingUser({
                      ...editingUser,
                      processingCenter: code,
                      district: '',
                      branch: 'Head Office',
                      segment: 'Corporate Banking',
                      segmentIds: ['Corporate Banking'],
                      bankingType: code === 'IFB_CORPORATE' ? 'IFB' : (editingUser.bankingType === 'IFB' ? 'CONVENTIONAL' : (editingUser.bankingType || 'CONVENTIONAL')),
                    });
                  } else {
                    setEditingUser({
                      ...editingUser,
                      processingCenter: '',
                      district: val,
                      branch: 'Head Office',
                    });
                  }
                }}
                className="input-field w-full"
              >
                {roleUpper === 'DISTDIR' && (
                  <optgroup label="Corporate Sectors & Corporate Center">
                    <option value="CPC:DMTS">Domestic Trade &amp; Services Sector</option>
                    <option value="CPC:MFG_AGR">Manufacturing &amp; Agriculture Sector</option>
                    <option value="CPC:INTL_TRADE">Import &amp; Export Sector</option>
                    <option value="CPC:INSTITUTIONAL">Institutional Banking Sector</option>
                    <option value="CPC:CORPORATE_CENTER">Corporate Center (All 4 Centers)</option>
                    <option value="CPC:IFB_CORPORATE">IFB Corporate Banking</option>
                  </optgroup>
                )}
                <optgroup label="Geographic Districts">
                  {districtOptions.length === 0 && <option value="">No districts configured</option>}
                  {districtOptions.map((d) => (
                    <option key={d} value={d}>{d}</option>
                  ))}
                </optgroup>
              </select>
              <span className="text-[10px] text-gray-500 mt-0.5 block">
                {activeCpc
                  ? 'Oversees all loans, collaterals, customers & approvals for this Corporate Sector / Center.'
                  : 'Oversees all branches, customers, workflows & escalations within this district.'}
              </span>
            </div>
          );
        }

        if (isBankWideRole || isHoDeptRole) {
          return (
            <div>
              <label className="font-semibold text-[#5B6472] block mb-1">Organizational Scope</label>
              <div className="input-field w-full bg-slate-50 text-[#00205B] font-semibold flex items-center">
                {isHoDeptRole ? 'Head Office — Segment / Department Scope' : 'Head Office — Bank-Wide (All Districts & Branches)'}
              </div>
            </div>
          );
        }

        const operatingBranches = branches.filter((b) => b.type !== 'DistrictOffice');
        const branchList = operatingBranches.length > 0 ? operatingBranches : branches;
        const isCorpRole = ['RO', 'RM'].includes(roleUpper);
        const selectedBranchVal = editingUser.branch === 'Head Office' && isCorpRole
          ? 'Head Office'
          : (editingUser.branch && editingUser.branch !== 'Head Office' ? editingUser.branch : (branchList[0]?.name || 'Main Branch'));
        return (
          <div>
            <label className="font-semibold text-[#5B6472] block mb-1">Domicile Operating Branch *</label>
            <select
              value={selectedBranchVal}
              onChange={(e) => {
                const nextBranch = e.target.value;
                const nextBranchObj = branches.find((b) => b.name === nextBranch || b.code === nextBranch);
                const isCorpCenterBr = Boolean(
                  nextBranchObj && (nextBranchObj.parentDistrictId === 'org-corp-center' || nextBranchObj.canonicalDistrictId === 'org-corp-center')
                );
                const segIsCorp = (editingUser.segment || '').toUpperCase().includes('CORPORATE');
                setEditingUser({
                  ...editingUser,
                  branch: nextBranch,
                  branchId: nextBranchObj?.id || null,
                  district: '',
                  segment: nextBranch === 'Head Office' ? 'Corporate Banking' : editingUser.segment,
                  processingCenter: nextBranch === 'Head Office'
                    ? (editingUser.processingCenter === 'CORPORATE_CENTER' ? '' : (editingUser.processingCenter || ''))
                    : (isCorpCenterBr && segIsCorp ? 'CORPORATE_CENTER' : ''),
                });
              }}
              className="input-field w-full"
            >
              {isCorpRole && (
                <option value="Head Office">Head Office (Corporate Sectors)</option>
              )}
              {branchList.map((b) => (
                <option key={b.id} value={b.name}>{b.name}</option>
              ))}
            </select>
          </div>
        );
      })()}
      {(() => {
        const canonicalSegs = segments.filter((s) => {
          const u = (s.name || '').toUpperCase();
          return !u.includes('IFB') && !u.includes('INTEREST-FREE') && !u.includes('INTEREST FREE');
        });
        const segOptions = canonicalSegs.length > 0 ? canonicalSegs : segments;
        return (
          <div>
            <label className="font-semibold text-[#5B6472] block mb-1">Primary Business Segment</label>
            <select
              value={editingUser.segment || (segOptions[0]?.name || 'Corporate Banking')}
              onChange={(e) => {
                const newSeg = e.target.value;
                const prevList: string[] = Array.isArray(editingUser.segmentIds)
                  ? editingUser.segmentIds
                  : (typeof editingUser.segmentIds === 'string' && editingUser.segmentIds.trim()
                      ? editingUser.segmentIds.split(',').map((x: string) => x.trim()).filter(Boolean)
                      : []);
                const nextList = prevList.includes(newSeg) ? prevList : [...prevList, newSeg];
                const curBranchObj = branches.find((b) => b.name === editingUser.branch || b.code === editingUser.branch);
                const isCorpCenterBr = Boolean(
                  curBranchObj && (curBranchObj.parentDistrictId === 'org-corp-center' || curBranchObj.canonicalDistrictId === 'org-corp-center')
                );
                const newSegIsCorp = newSeg.toUpperCase().includes('CORPORATE');
                const nextCpc = !newSegIsCorp
                  ? ''
                  : (isCorpCenterBr && ['RO', 'RM'].includes((editingUser.role || 'RO').toUpperCase())
                      ? 'CORPORATE_CENTER'
                      : (editingUser.processingCenter || ''));
                setEditingUser({ ...editingUser, segment: newSeg, segmentIds: nextList, processingCenter: nextCpc });
              }}
              className="input-field w-full"
            >
              {segOptions.map((s) => (
                <option key={s.id} value={s.name}>{s.name}</option>
              ))}
            </select>
          </div>
        );
      })()}
      <div>
        <label className="font-semibold text-[#5B6472] block mb-1">Banking Classification</label>
        <select
          value={(editingUser.bankingType || 'ALL').toUpperCase()}
          onChange={(e) => setEditingUser({ ...editingUser, bankingType: e.target.value })}
          className="input-field w-full"
        >
          <option value="ALL">All (Conventional &amp; IFB)</option>
          <option value="CONVENTIONAL">Conventional Banking</option>
          <option value="IFB">Interest-Free Banking (IFB)</option>
        </select>
      </div>
      {(() => {
        const roleUp = (editingUser.role || 'RO').toUpperCase();
        if (!['RO', 'RM'].includes(roleUp)) return null;
        const segUp = (editingUser.segment || '').toUpperCase();
        const isEligibleCorpRole = segUp.includes('CORPORATE') || editingUser.branch === 'Head Office';
        if (!isEligibleCorpRole) return null;

        const curBranchObj = branches.find((b) => b.name === editingUser.branch || b.code === editingUser.branch);
        const isCorpCenterBr = Boolean(
          curBranchObj && (curBranchObj.parentDistrictId === 'org-corp-center' || curBranchObj.canonicalDistrictId === 'org-corp-center')
        );
        const bt = (editingUser.bankingType || 'ALL').toUpperCase();

        if (isCorpCenterBr) {
          return (
            <div>
              <label className="font-semibold text-[#5B6472] block mb-1">
                Corporate Center Hierarchy
              </label>
              <div className="input-field w-full bg-blue-50 border-blue-200 text-[#00205B] font-semibold text-xs py-2">
                Corporate Center ({editingUser.branch})
              </div>
              <span className="text-[10px] text-gray-500 mt-0.5 block">
                Keeps {editingUser.branch} for reporting; Corporate loans, collaterals &amp; customers route to the Corporate Center Director. Onboarding access requests for this branch are approved automatically by the Corporate Centers Director (DISTDIR).
              </span>
            </div>
          );
        }

        if (editingUser.branch !== 'Head Office') return null;

        return (
          <div>
            <label className="font-semibold text-[#5B6472] block mb-1">
              Corporate Sector *
            </label>
            <select
              value={editingUser.processingCenter || ''}
              onChange={(e) => setEditingUser({
                ...editingUser,
                processingCenter: e.target.value,
                branch: 'Head Office',
                segment: 'Corporate Banking',
                segmentIds: ['Corporate Banking'],
                district: '',
                bankingType: e.target.value === 'IFB_CORPORATE' ? 'IFB' : editingUser.bankingType,
              })}
              className="input-field w-full"
            >
              <option value="">Select Corporate Sector...</option>
              {bt === 'IFB' ? (
                <option value="IFB_CORPORATE">IFB Corporate Banking (Head Office)</option>
              ) : (
                <>
                  <option value="DMTS">Domestic Trade &amp; Services Sector</option>
                  <option value="MFG_AGR">Manufacturing &amp; Agriculture Sector</option>
                  <option value="INTL_TRADE">Import &amp; Export Sector</option>
                  <option value="INSTITUTIONAL">Institutional Banking Sector</option>
                  {bt === 'ALL' && (
                    <option value="IFB_CORPORATE">IFB Corporate Banking (Head Office)</option>
                  )}
                </>
              )}
            </select>
            <span className="text-[10px] text-gray-500 mt-0.5 block">
              Assigns this Head Office RO/RM to one of the 4 Corporate Sectors (or IFB Corporate).
            </span>
          </div>
        );
      })()}

      {mode === 'ADMIN' && (
        <div>
          <label className="font-semibold text-[#5B6472] block mb-1">
            Password
          </label>
          <input
            type="password"
            placeholder={editingUser.id ? 'Leave blank to keep current password' : 'Leave blank to set a system-generated temporary password'}
            value={editingUser.password || ''}
            onChange={(e) => setEditingUser({ ...editingUser, password: e.target.value })}
            className="input-field w-full"
          />
          <span className="text-[10px] text-gray-500 mt-0.5 block">
            Policy: min 8 chars, 1 uppercase, 1 digit, 1 special char.
          </span>
        </div>
      )}

      <div className="sm:col-span-2">
        <label className="font-semibold text-[#5B6472] block mb-1">Authorized Business Segment(s) (Multi-Select)</label>
        <div className="flex flex-wrap gap-2 p-2 border border-[#E2E8F0] rounded bg-slate-50">
          {(segments.filter((s) => {
            const u = (s.name || '').toUpperCase();
            return !u.includes('IFB') && !u.includes('INTEREST-FREE') && !u.includes('INTEREST FREE');
          }).length > 0
            ? segments.filter((s) => {
                const u = (s.name || '').toUpperCase();
                return !u.includes('IFB') && !u.includes('INTEREST-FREE') && !u.includes('INTEREST FREE');
              })
            : segments
          ).map((s) => {
            const currentSegs: string[] = Array.isArray(editingUser.segmentIds)
              ? editingUser.segmentIds
              : (typeof editingUser.segmentIds === 'string' && editingUser.segmentIds.trim()
                  ? editingUser.segmentIds.split(',').map((x: string) => x.trim()).filter(Boolean)
                  : [editingUser.segment || 'Corporate Banking']);
            const checked = currentSegs.includes(s.name);
            return (
              <label key={s.id} className="flex items-center gap-1.5 text-xs text-[#00205B] cursor-pointer bg-white px-2 py-1 rounded border border-[#CBD5E1]">
                <input
                  type="checkbox"
                  checked={checked}
                  onChange={(e) => {
                    const next = e.target.checked
                      ? [...currentSegs, s.name]
                      : currentSegs.filter((x) => x !== s.name);
                    setEditingUser({ ...editingUser, segmentIds: next });
                  }}
                  className="rounded text-[#00205B]"
                />
                <span className="font-medium">{s.name}</span>
              </label>
            );
          })}
        </div>
      </div>

      {mode === 'ADMIN' && (
        <div className="sm:col-span-2 flex items-center gap-2 pt-2">
          <input
            type="checkbox"
            id="userActiveCheck"
            checked={editingUser.active !== false}
            onChange={(e) => setEditingUser({ ...editingUser, active: e.target.checked })}
            className="w-4 h-4 rounded text-[#00205B] focus:ring-[#3E7AB0] cursor-pointer"
          />
          <label htmlFor="userActiveCheck" className="font-semibold text-[#101828] cursor-pointer">
            Active Account (Login Allowed)
          </label>
        </div>
      )}

      {mode === 'ONBOARDING' && (
        <div className="sm:col-span-2 pt-1">
          <label className="font-semibold text-[#5B6472] block mb-1">
            Access Request Business Justification *
          </label>
          <textarea
            rows={3}
            value={justification}
            onChange={(e) => onJustificationChange?.(e.target.value)}
            placeholder="Describe your job responsibility, organizational unit, and why you require access to CBAIMS..."
            className="input-field w-full"
          />
        </div>
      )}
    </div>
  );
};
