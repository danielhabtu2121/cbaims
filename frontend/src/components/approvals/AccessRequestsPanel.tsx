import React, { useEffect, useState } from 'react';
import {
  CheckCircle2,
  XCircle,
  RotateCcw,
  RefreshCw,
  AlertCircle,
  UserCheck,
  Clock,
  Sliders,
} from 'lucide-react';
import {
  AccessRequestDto,
  AccessRequestHistoryDto,
  Branch,
  BusinessSegment,
  OrganizationalUnit,
  UserSession,
} from '../../types';
import { cimsApi } from '../../api/cimsApi';
import { UserFormFields, buildNormalizedUserPayload } from '../admin/UserFormFields';
import { formatRoleLabel, formatStatusLabel } from '../../utils/formatters';

interface AccessRequestsPanelProps {
  currentUser: UserSession;
  branches: Branch[];
  orgUnits: OrganizationalUnit[];
  segments: BusinessSegment[];
  onProvisioned?: () => Promise<void> | void;
}

export const AccessRequestsPanel: React.FC<AccessRequestsPanelProps> = ({
  branches,
  orgUnits,
  segments,
  onProvisioned,
}) => {
  const [requests, setRequests] = useState<AccessRequestDto[]>([]);
  const [localOrgUnits, setLocalOrgUnits] = useState<OrganizationalUnit[]>(orgUnits || []);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [bannerMsg, setBannerMsg] = useState<string | null>(null);

  const [selectedReq, setSelectedReq] = useState<AccessRequestDto | null>(null);
  const [selectedHistory, setSelectedHistory] = useState<AccessRequestHistoryDto[]>([]);
  const [reviewForm, setReviewForm] = useState<any>(null);
  const [decisionComments, setDecisionComments] = useState('');
  const [acting, setActing] = useState(false);

  const loadPending = async () => {
    setLoading(true);
    setError(null);
    try {
      const [list, ref] = await Promise.all([
        cimsApi.getPendingAccessRequests(),
        localOrgUnits.length === 0 ? cimsApi.getAccessRequestReferenceData().catch(() => null) : Promise.resolve(null),
      ]);
      setRequests(Array.isArray(list) ? list : []);
      if (ref && Array.isArray(ref.orgUnits)) {
        setLocalOrgUnits(ref.orgUnits);
      }
    } catch (e: any) {
      setError(e?.message || 'Unable to load pending employee access requests.');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadPending();
  }, []);

  const openReview = async (req: AccessRequestDto) => {
    setSelectedReq(req);
    setDecisionComments('');
    setError(null);
    setReviewForm({
      username: req.adUsername,
      name: req.fullName,
      fullName: req.fullName,
      email: req.email || '',
      phone: req.phone || '',
      role: req.requestedRole,
      branch: req.requestedBranch || 'Head Office',
      branchId: req.requestedBranchId || undefined,
      district: req.requestedDistrict || '',
      districtId: req.requestedDistrictId || undefined,
      processingCenter: req.requestedProcessingCenter || '',
      segment: req.requestedSegment,
      segmentIds: req.requestedSegmentIds
        ? req.requestedSegmentIds.split(',').map((s) => s.trim()).filter(Boolean)
        : [req.requestedSegment],
      bankingType: req.requestedBankingType || 'ALL',
    });
    try {
      const detail = await cimsApi.getAccessRequestDetail(req.id);
      setSelectedHistory(Array.isArray(detail?.history) ? detail.history : []);
    } catch {
      setSelectedHistory([]);
    }
  };

  const handleApprove = async () => {
    if (!selectedReq || !reviewForm) return;
    setActing(true);
    setError(null);
    try {
      const effectiveOrgUnits = localOrgUnits.length > 0 ? localOrgUnits : orgUnits;
      const districtsList = effectiveOrgUnits.filter((o) => o.unitType === 'DISTRICT').map((d) => ({ ...d, districtName: d.name }));
      const normalized = buildNormalizedUserPayload(reviewForm, branches, districtsList, effectiveOrgUnits, segments, 'APPROVAL_REVIEW');
      await cimsApi.approveAccessRequest(selectedReq.id, {
        approvedRole: normalized.role,
        approvedBranch: normalized.branch,
        approvedDistrict: normalized.district,
        approvedProcessingCenter: normalized.processingCenter,
        approvedSegment: normalized.segment,
        approvedSegmentIds: normalized.segmentIds,
        approvedBankingType: normalized.bankingType,
        comments: decisionComments.trim() || 'Approved',
      });
      setBannerMsg(`Approved access request ${selectedReq.requestNumber} and provisioned user '${selectedReq.adUsername}'.`);
      setSelectedReq(null);
      await loadPending();
      if (onProvisioned) await onProvisioned();
    } catch (e: any) {
      setError(e?.message || 'Approval failed.');
    } finally {
      setActing(false);
    }
  };

  const handleReject = async () => {
    if (!selectedReq) return;
    if (!decisionComments.trim()) {
      setError('A rejection reason is mandatory.');
      return;
    }
    setActing(true);
    setError(null);
    try {
      await cimsApi.rejectAccessRequest(selectedReq.id, decisionComments.trim());
      setBannerMsg(`Rejected access request ${selectedReq.requestNumber}.`);
      setSelectedReq(null);
      await loadPending();
    } catch (e: any) {
      setError(e?.message || 'Rejection failed.');
    } finally {
      setActing(false);
    }
  };

  const handleReturn = async () => {
    if (!selectedReq) return;
    if (!decisionComments.trim()) {
      setError('Please enter return comments explaining what the employee must update.');
      return;
    }
    setActing(true);
    setError(null);
    try {
      await cimsApi.returnAccessRequest(selectedReq.id, decisionComments.trim());
      setBannerMsg(`Returned access request ${selectedReq.requestNumber} to the employee.`);
      setSelectedReq(null);
      await loadPending();
    } catch (e: any) {
      setError(e?.message || 'Return action failed.');
    } finally {
      setActing(false);
    }
  };

  return (
    <div className="space-y-4">
      <div className="bg-white rounded-xl border border-slate-200 p-4 flex flex-wrap items-center justify-between gap-3 shadow-xs">
        <div>
          <h2 className="text-base font-bold text-[#00205B] flex items-center gap-2">
            <UserCheck className="w-4 h-4 text-blue-700" />
            Employee Access Request Approvals
          </h2>
          <p className="text-xs text-slate-500 mt-0.5">
            Employee onboarding requests assigned to your review.
          </p>
        </div>
        <button
          type="button"
          onClick={loadPending}
          className="btn-secondary text-xs py-1.5 px-3 flex items-center gap-1.5"
        >
          <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} />
          Refresh Queue
        </button>
      </div>

      {error && (
        <div className="p-3 bg-red-50 border border-red-200 text-red-700 text-xs rounded-lg flex items-center gap-2">
          <AlertCircle className="w-4 h-4 shrink-0" />
          <span>{error}</span>
        </div>
      )}

      {bannerMsg && (
        <div className="p-3 bg-emerald-50 border border-emerald-200 text-emerald-800 text-xs rounded-lg flex items-center gap-2">
          <CheckCircle2 className="w-4 h-4 shrink-0" />
          <span>{bannerMsg}</span>
        </div>
      )}

      <div className="cims-card overflow-x-auto">
        <table className="w-full text-left text-xs">
          <thead className="bg-[#EFF5FB] border-b border-[#E2E8F0] text-[#5B6472] font-semibold">
            <tr>
              <th className="p-3">Request #</th>
              <th className="p-3">Employee (AD)</th>
              <th className="p-3">Requested Role</th>
              <th className="p-3">Branch / District / Sector</th>
              <th className="p-3">Segment &amp; Banking</th>
              <th className="p-3">Approval Tier</th>
              <th className="p-3 text-right">Action</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-[#E2E8F0]">
            {!loading && requests.length === 0 && (
              <tr>
                <td colSpan={7} className="p-8 text-center text-slate-500">
                  <Clock className="w-6 h-6 mx-auto text-slate-300 mb-1.5" />
                  No employee access requests awaiting your approval.
                </td>
              </tr>
            )}
            {requests.map((r) => (
              <tr key={r.id} className="hover:bg-[#EFF5FB]">
                <td className="p-3 font-mono font-bold text-[#00205B]">{r.requestNumber}</td>
                <td className="p-3">
                  <div className="font-bold text-slate-900">{r.fullName}</div>
                  <div className="text-[11px] text-slate-500 font-mono">{r.adUsername}{r.employeeId ? ` • ID ${r.employeeId}` : ''}</div>
                </td>
                <td className="p-3 font-bold text-blue-900">{formatRoleLabel(r.requestedRole)}</td>
                <td className="p-3">
                  <div>{r.requestedBranch || 'Head Office'}</div>
                  <div className="text-[11px] text-slate-500">
                    {r.requestedProcessingCenter || r.requestedDistrict || 'Head Office'}
                  </div>
                </td>
                <td className="p-3">
                  <div>{r.requestedSegment}</div>
                  <div className="text-[11px] text-slate-500">{r.requestedBankingType}</div>
                </td>
                <td className="p-3">
                  <span className="px-2 py-0.5 rounded bg-blue-100 text-blue-800 text-[10px] font-bold">
                    {formatStatusLabel(r.approvalTier)}
                  </span>
                  <div className="text-[10px] text-slate-500 mt-0.5">
                    {r.assignedApproverName || `Awaiting ${formatRoleLabel(r.requiredApproverRole)}`}
                  </div>
                </td>
                <td className="p-3 text-right">
                  <button
                    type="button"
                    onClick={() => openReview(r)}
                    className="btn-primary text-xs py-1 px-3 inline-flex items-center gap-1"
                  >
                    <Sliders className="w-3 h-3" />
                    Review Request
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {/* Review Modal */}
      {selectedReq && reviewForm && (
        <div className="fixed inset-0 z-50 bg-black/50 flex items-center justify-center p-4">
          <div className="bg-white rounded-xl p-6 max-w-2xl w-full shadow-2xl space-y-4 max-h-[90vh] overflow-y-auto">
            <div className="flex items-center justify-between border-b border-slate-100 pb-3">
              <div>
                <h3 className="text-base font-bold text-[#00205B]">
                  Review Access Request — {selectedReq.requestNumber}
                </h3>
                <p className="text-[11px] text-slate-500">
                  Approval Level: <strong>{formatStatusLabel(selectedReq.approvalTier)}</strong> • Approver: <strong>{selectedReq.assignedApproverName || formatRoleLabel(selectedReq.requiredApproverRole)}</strong> • Account: <strong>{selectedReq.adUsername}</strong>
                </p>
              </div>
              <button
                type="button"
                onClick={() => setSelectedReq(null)}
                className="text-xs text-slate-500 hover:text-slate-800 font-semibold"
              >
                Close
              </button>
            </div>

            <div className="p-3 bg-slate-50 border border-slate-200 rounded-lg text-xs space-y-1">
              <div className="font-bold text-slate-700">Employee Justification</div>
              <p className="text-slate-600">{selectedReq.justification}</p>
              {(selectedReq.adDepartmentSnapshot || selectedReq.adTitleSnapshot) && (
                <div className="text-[10px] text-slate-400 pt-1">
                  AD Snapshot: Dept="{selectedReq.adDepartmentSnapshot || '—'}" | Title="{selectedReq.adTitleSnapshot || '—'}"
                </div>
              )}
            </div>

            <UserFormFields
              mode="APPROVAL_REVIEW"
              value={reviewForm}
              onChange={setReviewForm}
              branches={branches}
              districts={(localOrgUnits.length > 0 ? localOrgUnits : orgUnits).filter((o) => o.unitType === 'DISTRICT').map((d) => ({ ...d, districtName: d.name }))}
              orgUnits={localOrgUnits.length > 0 ? localOrgUnits : orgUnits}
              segments={segments}
            />

            <div>
              <label className="font-semibold text-[#5B6472] text-xs block mb-1">
                Approver Decision Comments (mandatory for Reject / Return)
              </label>
              <textarea
                rows={2}
                value={decisionComments}
                onChange={(e) => setDecisionComments(e.target.value)}
                placeholder="Enter approval remarks, scope adjustments, or reason for rejection/return..."
                className="input-field w-full text-xs"
              />
            </div>

            {selectedHistory.length > 0 && (
              <div className="text-[11px] bg-slate-50 rounded p-2.5 space-y-1">
                <div className="font-bold text-slate-600">Audit Trail</div>
                {selectedHistory.map((h) => (
                  <div key={h.id} className="flex justify-between text-slate-600">
                    <span><strong>{h.action}</strong> ({h.actorId}): {h.comments}</span>
                    <span className="text-slate-400">{String(h.createdAt).slice(0, 16).replace('T', ' ')}</span>
                  </div>
                ))}
              </div>
            )}

            <div className="flex flex-wrap justify-end gap-2 pt-3 border-t border-slate-100">
              <button
                type="button"
                disabled={acting}
                onClick={handleReject}
                className="px-3 py-1.5 text-xs font-semibold text-red-700 bg-red-50 hover:bg-red-100 border border-red-200 rounded-lg inline-flex items-center gap-1 cursor-pointer"
              >
                <XCircle className="w-3.5 h-3.5" />
                Reject
              </button>
              <button
                type="button"
                disabled={acting}
                onClick={handleReturn}
                className="px-3 py-1.5 text-xs font-semibold text-amber-800 bg-amber-50 hover:bg-amber-100 border border-amber-200 rounded-lg inline-flex items-center gap-1 cursor-pointer"
              >
                <RotateCcw className="w-3.5 h-3.5" />
                Return for Correction
              </button>
              <button
                type="button"
                disabled={acting}
                onClick={handleApprove}
                className="btn-primary text-xs inline-flex items-center gap-1"
              >
                <CheckCircle2 className="w-3.5 h-3.5" />
                {acting ? 'Provisioning...' : 'Approve & Provision User'}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
