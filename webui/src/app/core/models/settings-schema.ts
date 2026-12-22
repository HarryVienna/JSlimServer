/**
 * The settings as the server describes them (`settings schema`, `pluginsettings schema`): the forms of the library,
 * the server, a player, the alarms and the plugins are drawn from it, knowing none of them.
 */

/** A value a field offers, as it is sent back, with its text */
export interface SchemaOption {
  value: string;
  label: string;
}

/** A field of `pluginsettings schema` and `settings schema` */
export interface SchemaField {
  key: string;
  label?: string;
  help?: string;
  type: string;
  optional?: number;
  /** what no value of an optional field means ("never"); without it the form's own word for none */
  none?: string;
  required?: number;
  pattern?: string;
  maxLength?: number;
  /** of a number; of a duration in its unit */
  min?: number;
  max?: number;
  /** of a duration: how it is shown and entered (seconds, minutes, hours, days); its value stays ISO (PT9M) */
  unit?: string;
  choices?: string[];
  /** the values the field offers with their texts (an enum's constants, a form's choices) */
  options?: SchemaOption[];
  choicesFrom?: string;
  items?: SchemaField;
  fields?: SchemaField[];
  unique?: number;
  readonly?: number;
  add?: string;
  remove?: string;
}

/** The settings of an area as their pages offer them (`settings schema library|server|player|alarms`) */
export interface SettingsForm {
  id: string;
  scope: 'server' | 'player';
  /** also the heading of the fields that lie in no record */
  title: string;
  help?: string;
  fields: SchemaField[];
}

/**
 * What the server answered to a change of a setting or to an action of a plugin: ok, or its errors by path (or one
 * for the whole change); an action may add a message
 */
export interface SettingAnswer {
  ok: boolean;
  message?: string;
  error?: string;
  fieldErrors: Record<string, string>;
}
