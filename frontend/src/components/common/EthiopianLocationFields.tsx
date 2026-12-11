import React, { useEffect, useId, useMemo, useState } from 'react';
import {
  ETHIOPIA_REGIONS,
  MANUAL_ENTRY_OPTION,
  findRegionDefinition,
  getSubdivisionsForRegion,
  getWoredasForSelection,
} from '../../data/ethiopiaLocations';

export interface EthiopianLocationValue {
  locationRegion?: string;
  locationCity?: string;
  locationSubcity?: string;
  locationWoreda?: string;
}

interface EthiopianLocationFieldsProps {
  region?: string;
  city?: string;
  subcity?: string;
  woreda?: string;
  onChange: (patch: EthiopianLocationValue) => void;
  inputClassName?: string;
  labelClassName?: string;
}

export const EthiopianLocationFields: React.FC<EthiopianLocationFieldsProps> = ({
  region = '',
  city = '',
  subcity = '',
  woreda = '',
  onChange,
  inputClassName = 'w-full p-2 border border-slate-300 rounded text-xs bg-white',
  labelClassName = 'block font-semibold mb-1',
}) => {
  const cityListId = useId();
  const regionDef = useMemo(() => findRegionDefinition(region), [region]);
  const subdivisions = useMemo(() => getSubdivisionsForRegion(region), [region]);
  const woredaOptions = useMemo(
    () => getWoredasForSelection(regionDef?.name ?? region, subcity),
    [regionDef?.name, region, subcity]
  );

  const [manualRegionMode, setManualRegionMode] = useState<boolean>(() => {
    const trimmed = (region || '').trim();
    return trimmed !== '' && !findRegionDefinition(trimmed);
  });

  const [manualSubcityMode, setManualSubcityMode] = useState<boolean>(() => {
    const trimmedSub = (subcity || '').trim();
    const subs = getSubdivisionsForRegion(region);
    return trimmedSub !== '' && subs.length > 0 && !subs.some((s) => s.name.toLowerCase() === trimmedSub.toLowerCase());
  });

  const [manualWoredaMode, setManualWoredaMode] = useState<boolean>(() => {
    const trimmedWoreda = (woreda || '').trim();
    const opts = getWoredasForSelection(region, subcity);
    return trimmedWoreda !== '' && opts.length > 0 && !opts.some((w) => w.toLowerCase() === trimmedWoreda.toLowerCase());
  });

  useEffect(() => {
    const trimmed = (region || '').trim();
    if (trimmed !== '' && !findRegionDefinition(trimmed)) {
      setManualRegionMode(true);
    } else if (trimmed !== '' && findRegionDefinition(trimmed)) {
      setManualRegionMode(false);
    }
  }, [region]);

  useEffect(() => {
    const trimmedSub = (subcity || '').trim();
    if (trimmedSub !== '' && subdivisions.length > 0 && !subdivisions.some((s) => s.name.toLowerCase() === trimmedSub.toLowerCase())) {
      setManualSubcityMode(true);
    }
  }, [subcity, subdivisions]);

  useEffect(() => {
    const trimmedWoreda = (woreda || '').trim();
    if (trimmedWoreda !== '' && woredaOptions.length > 0 && !woredaOptions.some((w) => w.toLowerCase() === trimmedWoreda.toLowerCase())) {
      setManualWoredaMode(true);
    }
  }, [woreda, woredaOptions]);

  const handleRegionSelect = (val: string) => {
    if (val === MANUAL_ENTRY_OPTION) {
      setManualRegionMode(true);
      setManualSubcityMode(true);
      setManualWoredaMode(true);
      onChange({ locationRegion: '', locationSubcity: '', locationWoreda: '' });
      return;
    }

    setManualRegionMode(false);
    setManualSubcityMode(false);
    setManualWoredaMode(false);

    const nextDef = findRegionDefinition(val);
    const trimmedCity = (city || '').trim();
    const isCharteredDefaultCity = ['Addis Ababa', 'Dire Dawa', 'Harar'].includes(trimmedCity);
    const nextCity = nextDef?.defaultCity
      ? (!trimmedCity || isCharteredDefaultCity ? nextDef.defaultCity : city)
      : (isCharteredDefaultCity ? '' : city);

    onChange({
      locationRegion: nextDef?.name || val,
      locationCity: nextCity,
      locationSubcity: '',
      locationWoreda: '',
    });
  };

  const handleSubcitySelect = (val: string) => {
    if (val === MANUAL_ENTRY_OPTION) {
      setManualSubcityMode(true);
      setManualWoredaMode(true);
      onChange({ locationSubcity: '', locationWoreda: '' });
      return;
    }
    setManualSubcityMode(false);
    setManualWoredaMode(false);
    onChange({ locationSubcity: val, locationWoreda: '' });
  };

  const handleWoredaSelect = (val: string) => {
    if (val === MANUAL_ENTRY_OPTION) {
      setManualWoredaMode(true);
      onChange({ locationWoreda: '' });
      return;
    }
    setManualWoredaMode(false);
    onChange({ locationWoreda: val });
  };

  const subdivisionLabel = regionDef?.subdivisionLabel || 'Sub-City / Zone';
  const showSubcityDropdown = !manualRegionMode && subdivisions.length > 0 && !manualSubcityMode;
  const showWoredaDropdown = !manualRegionMode && !manualSubcityMode && woredaOptions.length > 0 && !manualWoredaMode;

  return (
    <>
      {/* 1. Region Dropdown (+ Manual Entry Fallback) */}
      <div>
        <div className="flex items-center justify-between gap-2 mb-1">
          <label className={`${labelClassName} mb-0`}>Region</label>
          {manualRegionMode && (
            <button
              type="button"
              onClick={() => {
                setManualRegionMode(false);
                onChange({ locationRegion: '', locationSubcity: '', locationWoreda: '' });
              }}
              className="text-[10px] font-semibold text-blue-600 hover:underline"
            >
              Use list
            </button>
          )}
        </div>
        {!manualRegionMode ? (
          <select
            value={regionDef ? regionDef.name : ''}
            onChange={(e) => handleRegionSelect(e.target.value)}
            className={inputClassName}
          >
            <option value="">-- Select Ethiopian Region / City Admin --</option>
            {ETHIOPIA_REGIONS.map((r) => (
              <option key={r.name} value={r.name}>
                {r.name}
              </option>
            ))}
            <option value={MANUAL_ENTRY_OPTION}>Other / Enter Manually...</option>
          </select>
        ) : (
          <input
            type="text"
            value={region}
            onChange={(e) => onChange({ locationRegion: e.target.value })}
            placeholder="Enter region manually"
            className={inputClassName}
          />
        )}
      </div>

      {/* 2. City / Town (Manual Entry + Verified Regional City Suggestions) */}
      <div>
        <label className={labelClassName}>City / Town</label>
        <input
          type="text"
          list={cityListId}
          value={city}
          onChange={(e) => onChange({ locationCity: e.target.value })}
          placeholder={regionDef?.defaultCity ? `e.g. ${regionDef.defaultCity}` : 'Enter city or town'}
          className={inputClassName}
        />
        <datalist id={cityListId}>
          {(regionDef?.majorCities || []).map((c) => (
            <option key={c} value={c} />
          ))}
        </datalist>
      </div>

      {/* 3. Dependent Sub-City / Zone Dropdown (+ Manual Entry Fallback) */}
      <div>
        <div className="flex items-center justify-between gap-2 mb-1">
          <label className={`${labelClassName} mb-0`}>{subdivisionLabel}</label>
          {manualSubcityMode && subdivisions.length > 0 && !manualRegionMode && (
            <button
              type="button"
              onClick={() => {
                setManualSubcityMode(false);
                setManualWoredaMode(false);
                onChange({ locationSubcity: '', locationWoreda: '' });
              }}
              className="text-[10px] font-semibold text-blue-600 hover:underline"
            >
              Use list
            </button>
          )}
        </div>
        {showSubcityDropdown ? (
          <select
            value={subdivisions.find((s) => s.name.toLowerCase() === (subcity || '').trim().toLowerCase())?.name || ''}
            onChange={(e) => handleSubcitySelect(e.target.value)}
            className={inputClassName}
          >
            <option value="">-- Select {subdivisionLabel} --</option>
            {subdivisions.map((s) => (
              <option key={s.name} value={s.name}>
                {s.name}
              </option>
            ))}
            <option value={MANUAL_ENTRY_OPTION}>Other / Enter Manually...</option>
          </select>
        ) : (
          <input
            type="text"
            value={subcity}
            onChange={(e) => onChange({ locationSubcity: e.target.value })}
            placeholder={`Enter ${subdivisionLabel.toLowerCase()} manually`}
            className={inputClassName}
          />
        )}
      </div>

      {/* 4. Dependent Woreda / District Dropdown (+ Manual Entry Fallback) */}
      <div>
        <div className="flex items-center justify-between gap-2 mb-1">
          <label className={`${labelClassName} mb-0`}>Woreda</label>
          {manualWoredaMode && woredaOptions.length > 0 && !manualRegionMode && !manualSubcityMode && (
            <button
              type="button"
              onClick={() => {
                setManualWoredaMode(false);
                onChange({ locationWoreda: '' });
              }}
              className="text-[10px] font-semibold text-blue-600 hover:underline"
            >
              Use list
            </button>
          )}
        </div>
        {showWoredaDropdown ? (
          <select
            value={woredaOptions.find((w) => w.toLowerCase() === (woreda || '').trim().toLowerCase()) || ''}
            onChange={(e) => handleWoredaSelect(e.target.value)}
            className={inputClassName}
          >
            <option value="">-- Select Woreda --</option>
            {woredaOptions.map((w) => (
              <option key={w} value={w}>
                {w}
              </option>
            ))}
            <option value={MANUAL_ENTRY_OPTION}>Other / Enter Manually...</option>
          </select>
        ) : (
          <input
            type="text"
            value={woreda}
            onChange={(e) => onChange({ locationWoreda: e.target.value })}
            placeholder="Enter woreda (e.g. Woreda 01)"
            className={inputClassName}
          />
        )}
      </div>
    </>
  );
};

