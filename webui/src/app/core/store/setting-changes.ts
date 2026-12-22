import { firstValueFrom } from 'rxjs';
import { RawSettingAnswer } from '../api/lms-raw';
import { mapSettingAnswer } from '../api/lms-mappers';
import { LmsApiService } from '../api/lms-api.service';
import { I18nService } from '../i18n/i18n.service';
import { SettingAnswer } from '../models/settings-schema';

/**
 * Sends a change of a setting or an action of a plugin (`settings set`, `pluginsettings set`, `<plugin> <action>`): the
 * server checks it and answers an error per field, then nothing is stored. No answer is an error of the whole change.
 */
export async function sendChange(api: LmsApiService, i18n: I18nService, playerId: string,
                                 command: (string | number)[]): Promise<SettingAnswer> {
  try {
    return mapSettingAnswer(await firstValueFrom(api.request<RawSettingAnswer>(playerId, command)));
  } catch {
    return { ok: false, fieldErrors: {}, error: i18n.t('msg.no-answer') };
  }
}

/** writes a value of a settings area as the server takes it from a client (`settings set <area> <path>:<value>`) */
export function sendSetting(api: LmsApiService, i18n: I18nService, playerId: string, area: string,
                            path: string, value: string): Promise<SettingAnswer> {
  return sendChange(api, i18n, playerId, ['settings', 'set', area, `${path}:${value}`]);
}

/**
 * The errors at the fields after a change of the path: the old one of the path goes, the answer's come; an error of
 * the whole change stands at the path
 */
export function errorsAfter(errors: Record<string, string>, path: string, answer: SettingAnswer,
                            prefix = ''): Record<string, string> {
  const next = { ...errors };
  delete next[prefix + path];
  Object.entries(answer.fieldErrors).forEach(([key, text]) => (next[prefix + key] = text));
  if (!answer.ok && Object.keys(answer.fieldErrors).length === 0) next[prefix + path] = answer.error ?? '';
  return next;
}

/** the errors of a scope (kept as `<scope>.<path>`) by their path */
export function errorsOf(errors: Record<string, string>, scope: string): Record<string, string> {
  const own: Record<string, string> = {};
  Object.entries(errors).forEach(([key, text]) => {
    if (key.startsWith(scope + '.')) own[key.slice(scope.length + 1)] = text;
  });
  return own;
}
