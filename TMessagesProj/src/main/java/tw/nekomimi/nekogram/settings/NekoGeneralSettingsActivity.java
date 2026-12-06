package tw.nekomimi.nekogram.settings;

import android.content.Context;
import android.content.DialogInterface;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.text.HtmlCompat;
import androidx.core.util.Pair;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;

import java.util.ArrayList;
import java.util.Locale;

import app.nekogram.translator.DeepLTranslator;
import okhttp3.HttpUrl;
import tw.nekomimi.nekogram.NekoConfig;
import tw.nekomimi.nekogram.helpers.PopupHelper;
import tw.nekomimi.nekogram.translator.GeminiSettings;
import tw.nekomimi.nekogram.translator.Translator;
import tw.nekomimi.nekogram.translator.TranslatorApps;

public class NekoGeneralSettingsActivity extends BaseNekoSettingsActivity {

    private int connectionRow;
    private int ipv6Row;
    private int connection2Row;

    private int translatorRow;
    private int showOriginalRow;
    private int translatorTypeRow;
    private int translatorExternalAppRow;
    private int deepLFormalityRow;
    private int geminiSettingsRow;
    private int translationProviderRow;
    private int translationTargetRow;
    private int doNotTranslateRow;
    private int autoTranslateRow;
    private int translator2Row;

    private int notificationRow;
    private int accentAsNotificationColorRow;
    private int silenceNonContactsRow;
    private int notification2Row;

    private int generalRow;
    private int hideStoriesRow;
    private int disabledInstantCameraRow;
    private int askBeforeCallRow;
    private int openArchiveOnPullRow;
    private int nameOrderRow;
    private int idTypeRow;
    private int general2Row;

    @Override
    protected void onItemClick(View view, int position, float x, float y) {
        if (position == ipv6Row) {
            NekoConfig.toggleIPv6();
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(NekoConfig.preferIPv6);
            }
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                if (UserConfig.getInstance(a).isClientActivated()) {
                    ConnectionsManager.getInstance(a).checkConnection();
                }
            }
        } else if (position == disabledInstantCameraRow) {
            NekoConfig.toggleDisabledInstantCamera();
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(NekoConfig.disableInstantCamera);
            }
        } else if (position == nameOrderRow) {
            ArrayList<String> arrayList = new ArrayList<>();
            ArrayList<Integer> types = new ArrayList<>();
            arrayList.add(LocaleController.getString(R.string.FirstLast));
            types.add(1);
            arrayList.add(LocaleController.getString(R.string.LastFirst));
            types.add(2);
            PopupHelper.show(arrayList, LocaleController.getString(R.string.NameOrder), types.indexOf(NekoConfig.nameOrder), getParentActivity(), view, i -> {
                NekoConfig.setNameOrder(types.get(i));
                listAdapter.notifyItemChanged(nameOrderRow, PARTIAL);
                parentLayout.rebuildAllFragmentViews(false, false);
            }, resourcesProvider);
        } else if (position == translationProviderRow) {
            Translator.showTranslationProviderSelector(getParentActivity(), view, changed -> {
                updateRows();
                listAdapter.notifyDataSetChanged();
            }, resourcesProvider);
        } else if (position == geminiSettingsRow) {
            showGeminiSettings();
        } else if (position == translationTargetRow) {
            Translator.showTranslationTargetSelector(this, view, () -> {
                listAdapter.notifyItemChanged(translationTargetRow, PARTIAL);
                if (getRestrictedLanguages().size() == 1) {
                    listAdapter.notifyItemChanged(doNotTranslateRow, PARTIAL);
                }
            }, true, resourcesProvider);
        } else if (position == deepLFormalityRow) {
            ArrayList<String> arrayList = new ArrayList<>();
            ArrayList<Integer> types = new ArrayList<>();
            arrayList.add(LocaleController.getString(R.string.DeepLFormalityDefault));
            types.add(DeepLTranslator.FORMALITY_DEFAULT);
            arrayList.add(LocaleController.getString(R.string.DeepLFormalityMore));
            types.add(DeepLTranslator.FORMALITY_MORE);
            arrayList.add(LocaleController.getString(R.string.DeepLFormalityLess));
            types.add(DeepLTranslator.FORMALITY_LESS);
            PopupHelper.show(arrayList, LocaleController.getString(R.string.DeepLFormality), types.indexOf(NekoConfig.deepLFormality), getParentActivity(), view, i -> {
                NekoConfig.setDeepLFormality(types.get(i));
                listAdapter.notifyItemChanged(deepLFormalityRow, PARTIAL);
            }, resourcesProvider);
        } else if (position == openArchiveOnPullRow) {
            NekoConfig.toggleOpenArchiveOnPull();
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(NekoConfig.openArchiveOnPull);
            }
        } else if (position == askBeforeCallRow) {
            NekoConfig.toggleAskBeforeCall();
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(NekoConfig.askBeforeCall);
            }
        } else if (position == idTypeRow) {
            ArrayList<String> arrayList = new ArrayList<>();
            ArrayList<Integer> types = new ArrayList<>();
            arrayList.add(LocaleController.getString(R.string.IdTypeHidden));
            types.add(NekoConfig.ID_TYPE_HIDDEN);
            arrayList.add(LocaleController.getString(R.string.IdTypeAPI));
            types.add(NekoConfig.ID_TYPE_API);
            arrayList.add(LocaleController.getString(R.string.IdTypeBOTAPI));
            types.add(NekoConfig.ID_TYPE_BOTAPI);
            PopupHelper.show(arrayList, LocaleController.getString(R.string.IdType), types.indexOf(NekoConfig.idType), getParentActivity(), view, i -> {
                NekoConfig.setIdType(types.get(i));
                listAdapter.notifyItemChanged(idTypeRow, PARTIAL);
                parentLayout.rebuildAllFragmentViews(false, false);
            }, resourcesProvider);
        } else if (position == accentAsNotificationColorRow) {
            NekoConfig.toggleAccentAsNotificationColor();
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(NekoConfig.accentAsNotificationColor);
            }
        } else if (position == silenceNonContactsRow) {
            NekoConfig.toggleSilenceNonContacts();
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(NekoConfig.silenceNonContacts);
            }
        } else if (position == translatorTypeRow) {
            Translator.showTranslatorTypeSelector(getParentActivity(), view, () -> {
                updateRows();
                listAdapter.notifyDataSetChanged();
            }, resourcesProvider);
        } else if (position == doNotTranslateRow) {
            presentFragment(new NekoLanguagesSelectActivity(NekoLanguagesSelectActivity.TYPE_RESTRICTED, true));
        } else if (position == autoTranslateRow) {
            NekoConfig.toggleAutoTranslate();
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(NekoConfig.autoTranslate);
            }
        } else if (position == showOriginalRow) {
            NekoConfig.toggleShowOriginal();
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(NekoConfig.showOriginal);
            }
        } else if (position == hideStoriesRow) {
            NekoConfig.toggleHideStories();
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(NekoConfig.hideStories);
            }
            getNotificationCenter().postNotificationName(NotificationCenter.storiesEnabledUpdate);
        } else if (position == translatorExternalAppRow) {
            Translator.showTranslationProviderSelector(getParentActivity(), view, param -> {
                listAdapter.notifyItemChanged(translatorExternalAppRow, PARTIAL);
            }, resourcesProvider);
        }
    }

    private void showGeminiSettings() {
        Context context = getParentActivity();
        if (context == null) {
            return;
        }
        GeminiSettings.Config saved = GeminiSettings.get();
        LinearLayout fields = new LinearLayout(context);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(8), AndroidUtilities.dp(24), AndroidUtilities.dp(8));

        EditText key = new EditText(context);
        key.setSingleLine(true);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setHint(R.string.GeminiApiKey);
        key.setText(saved.apiKey());
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        }
        fields.addView(key);

        EditText baseUrl = new EditText(context);
        baseUrl.setSingleLine(true);
        baseUrl.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        baseUrl.setHint(R.string.GeminiBaseUrl);
        baseUrl.setText(saved.baseUrl().toString());
        fields.addView(baseUrl);

        AutoCompleteTextView model = new AutoCompleteTextView(context);
        model.setSingleLine(true);
        model.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        model.setHint(R.string.GeminiModel);
        model.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_dropdown_item_1line,
                new String[]{GeminiSettings.DEFAULT_MODEL, "gemini-3.1-flash-lite", "gemini-2.5-flash-lite"}));
        model.setText(saved.model(), false);
        model.setOnClickListener(view -> model.showDropDown());
        fields.addView(model);

        EditText prompt = new EditText(context);
        prompt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        prompt.setMinLines(3);
        prompt.setMaxLines(6);
        prompt.setGravity(Gravity.TOP | Gravity.START);
        prompt.setHint(R.string.GeminiSystemPrompt);
        prompt.setText(saved.prompt());
        fields.addView(prompt);

        ScrollView scroll = new ScrollView(context);
        scroll.addView(fields);
        AlertDialog dialog = new AlertDialog.Builder(context, resourcesProvider)
                .setTitle(LocaleController.getString(R.string.GeminiSettings))
                .setMessage(LocaleController.getString(R.string.GeminiSettingsAbout))
                .setView(scroll)
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .setPositiveButton(LocaleController.getString(R.string.Save), null)
                .create();
        if (showDialog(dialog) == null) {
            return;
        }
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(view -> {
            String apiKey = key.getText().toString().trim();
            if (!apiKey.matches("[!-~]{0,4096}")) {
                key.setError(LocaleController.getString(R.string.GeminiInvalidKey));
                return;
            }
            HttpUrl endpoint;
            try {
                endpoint = GeminiSettings.parseBaseUrl(baseUrl.getText().toString());
            } catch (IllegalArgumentException error) {
                baseUrl.setError(LocaleController.getString(R.string.GeminiInvalidBaseUrl));
                return;
            }
            String modelId;
            try {
                modelId = GeminiSettings.parseModel(model.getText().toString());
            } catch (IllegalArgumentException error) {
                model.setError(LocaleController.getString(R.string.GeminiInvalidModel));
                return;
            }
            Runnable save = () -> {
                try {
                    if (!GeminiSettings.save(endpoint, modelId, apiKey, prompt.getText().toString())) {
                        Toast.makeText(context, LocaleController.getString(R.string.GeminiKeySessionOnly), Toast.LENGTH_LONG).show();
                    }
                    listAdapter.notifyItemChanged(geminiSettingsRow, PARTIAL);
                    dialog.dismiss();
                } catch (RuntimeException error) {
                    Toast.makeText(context, LocaleController.getString(R.string.GeminiSaveFailed), Toast.LENGTH_LONG).show();
                }
            };
            boolean changedHost = !saved.baseUrl().host().equals(endpoint.host()) || saved.baseUrl().port() != endpoint.port();
            boolean newKeyForProxy = !HttpUrl.get(GeminiSettings.DEFAULT_BASE_URL).host().equals(endpoint.host())
                    && !apiKey.equals(saved.apiKey());
            if (!apiKey.isEmpty() && (changedHost || newKeyForProxy)) {
                new AlertDialog.Builder(context, resourcesProvider)
                        .setTitle(LocaleController.getString(R.string.GeminiSettings))
                        .setMessage(LocaleController.formatString("GeminiConfirmHost", R.string.GeminiConfirmHost, endpoint.host() + (endpoint.port() == 443 ? "" : ":" + endpoint.port())))
                        .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                        .setPositiveButton(LocaleController.getString(R.string.Save), (confirmation, which) -> save.run())
                        .show();
            } else {
                save.run();
            }
        });
    }

    @Override
    protected BaseListAdapter createAdapter(Context context) {
        return new ListAdapter(context);
    }

    @Override
    protected String getActionBarTitle() {
        return LocaleController.getString(R.string.General);
    }

    @Override
    protected void updateRows() {
        super.updateRows();

        connectionRow = addRow("connection");
        ipv6Row = addRow("ipv6");
        connection2Row = addRow();

        translatorRow = addRow("translator");
        translatorTypeRow = addRow("translatorType");
        if (NekoConfig.transType != NekoConfig.TRANS_TYPE_EXTERNAL) {
            translatorExternalAppRow = -1;
            showOriginalRow = NekoConfig.transType == NekoConfig.TRANS_TYPE_NEKO ? addRow("showOriginalRow") : -1;
            translationProviderRow = addRow("translationProvider");
            deepLFormalityRow = NekoConfig.translationProvider.equals(Translator.PROVIDER_DEEPL) ? addRow("deepLFormality") : -1;
            geminiSettingsRow = Translator.isGemini() ? addRow("geminiSettings") : -1;
            translationTargetRow = addRow("translationTarget");
            doNotTranslateRow = addRow("doNotTranslate");
            autoTranslateRow = addRow("autoTranslate");
        } else {
            translatorExternalAppRow = addRow("translatorExternalApp");
            showOriginalRow = -1;
            translationProviderRow = -1;
            deepLFormalityRow = -1;
            geminiSettingsRow = -1;
            translationTargetRow = -1;
            doNotTranslateRow = -1;
            autoTranslateRow = -1;
        }
        translator2Row = addRow();

        notificationRow = addRow("notification");
        accentAsNotificationColorRow = addRow("accentAsNotificationColor");
        silenceNonContactsRow = addRow("silenceNonContacts");
        notification2Row = addRow();

        generalRow = addRow("general");
        hideStoriesRow = addRow("hideStories");
        disabledInstantCameraRow = addRow("disabledInstantCamera");
        askBeforeCallRow = addRow("askBeforeCall");
        openArchiveOnPullRow = addRow("openArchiveOnPull");
        nameOrderRow = addRow("nameOrder");
        idTypeRow = addRow("idType");
        general2Row = addRow();
    }

    @Override
    protected String getKey() {
        return "g";
    }

    private ArrayList<String> getRestrictedLanguages() {
        String currentLang = Translator.stripLanguageCode(Translator.getCurrentTargetLanguage());
        ArrayList<String> langCodes = new ArrayList<>(NekoConfig.restrictedLanguages);
        if (!langCodes.contains(currentLang)) {
            langCodes.add(currentLang);
        }
        return langCodes;
    }

    private class ListAdapter extends BaseListAdapter {

        public ListAdapter(Context context) {
            super(context);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position, boolean partial, boolean divider) {
            switch (holder.getItemViewType()) {
                case TYPE_SETTINGS: {
                    TextSettingsCell textCell = (TextSettingsCell) holder.itemView;
                    textCell.setCanDisable(true);
                    if (position == nameOrderRow) {
                        String value = switch (NekoConfig.nameOrder) {
                            case 2 -> LocaleController.getString(R.string.LastFirst);
                            default -> LocaleController.getString(R.string.FirstLast);
                        };
                        textCell.setTextAndValue(LocaleController.getString(R.string.NameOrder), value, partial, divider);
                    } else if (position == translationProviderRow) {
                        Pair<ArrayList<String>, ArrayList<String>> providers = Translator.getProviders();
                        ArrayList<String> names = providers.first;
                        ArrayList<String> types = providers.second;
                        if (names == null || types == null) {
                            return;
                        }
                        int index = types.indexOf(NekoConfig.translationProvider);
                        if (index < 0) {
                            textCell.setTextAndValue(LocaleController.getString(R.string.TranslationProviderShort), "", partial, divider);
                        } else {
                            String value = names.get(index);
                            textCell.setTextAndValue(LocaleController.getString(R.string.TranslationProviderShort), value, partial, divider);
                        }
                    } else if (position == translationTargetRow) {
                        String language = NekoConfig.translationTarget;
                        CharSequence value;
                        if (language.equals("app")) {
                            value = LocaleController.getString(R.string.TranslationTargetApp);
                        } else {
                            Locale locale = Locale.forLanguageTag(language);
                            if (!TextUtils.isEmpty(locale.getScript())) {
                                value = HtmlCompat.fromHtml(locale.getDisplayScript(), HtmlCompat.FROM_HTML_MODE_LEGACY);
                            } else {
                                value = locale.getDisplayName();
                            }
                        }
                        textCell.setTextAndValue(LocaleController.getString(R.string.TranslationTarget), value, partial, divider);
                    } else if (position == geminiSettingsRow) {
                        textCell.setTextAndValue(LocaleController.getString(R.string.GeminiSettings), GeminiSettings.model(), partial, divider);
                    } else if (position == deepLFormalityRow) {
                        String value = switch (NekoConfig.deepLFormality) {
                            case DeepLTranslator.FORMALITY_DEFAULT ->
                                    LocaleController.getString(R.string.DeepLFormalityDefault);
                            case DeepLTranslator.FORMALITY_MORE ->
                                    LocaleController.getString(R.string.DeepLFormalityMore);
                            default -> LocaleController.getString(R.string.DeepLFormalityLess);
                        };
                        textCell.setTextAndValue(LocaleController.getString(R.string.DeepLFormality), value, partial, divider);
                    } else if (position == idTypeRow) {
                        String value = switch (NekoConfig.idType) {
                            case NekoConfig.ID_TYPE_HIDDEN ->
                                    LocaleController.getString(R.string.IdTypeHidden);
                            case NekoConfig.ID_TYPE_BOTAPI ->
                                    LocaleController.getString(R.string.IdTypeBOTAPI);
                            default -> LocaleController.getString(R.string.IdTypeAPI);
                        };
                        textCell.setTextAndValue(LocaleController.getString(R.string.IdType), value, partial, divider);
                    } else if (position == translatorTypeRow) {
                        String value = switch (NekoConfig.transType) {
                            case NekoConfig.TRANS_TYPE_TG ->
                                    LocaleController.getString(R.string.TranslatorTypeTG);
                            case NekoConfig.TRANS_TYPE_EXTERNAL ->
                                    LocaleController.getString(R.string.TranslatorTypeExternal);
                            default -> LocaleController.getString(R.string.TranslatorTypeNeko);
                        };
                        textCell.setTextAndValue(LocaleController.getString(R.string.TranslatorType), value, partial, divider);
                    } else if (position == doNotTranslateRow) {
                        ArrayList<String> langCodes = getRestrictedLanguages();
                        CharSequence value;
                        if (langCodes.size() == 1) {
                            Locale locale = Locale.forLanguageTag(langCodes.get(0));
                            if (!TextUtils.isEmpty(locale.getScript())) {
                                value = HtmlCompat.fromHtml(locale.getDisplayScript(), HtmlCompat.FROM_HTML_MODE_LEGACY);
                            } else {
                                value = locale.getDisplayName();
                            }
                        } else {
                            value = LocaleController.formatPluralString("Languages", langCodes.size());
                        }
                        textCell.setTextAndValue(LocaleController.getString(R.string.DoNotTranslate), value, partial, divider);
                    } else if (position == translatorExternalAppRow) {
                        var app = TranslatorApps.getTranslatorApp();
                        if (app != null) {
                            textCell.setTextAndValue(LocaleController.getString(R.string.TranslationProviderShort), app.title, partial, divider);
                        } else {
                            textCell.setTextAndValue(LocaleController.getString(R.string.TranslationProviderShort), "", partial, divider);
                        }
                    }
                    break;
                }
                case TYPE_CHECK: {
                    TextCheckCell textCell = (TextCheckCell) holder.itemView;
                    textCell.setEnabled(true, null);
                    if (position == ipv6Row) {
                        textCell.setTextAndCheck(LocaleController.getString(R.string.PreferIPv6), NekoConfig.preferIPv6, divider);
                    } else if (position == disabledInstantCameraRow) {
                        textCell.setTextAndCheck(LocaleController.getString(R.string.DisableInstantCamera), NekoConfig.disableInstantCamera, divider);
                    } else if (position == openArchiveOnPullRow) {
                        textCell.setTextAndCheck(LocaleController.getString(R.string.OpenArchiveOnPull), NekoConfig.openArchiveOnPull, divider);
                    } else if (position == askBeforeCallRow) {
                        textCell.setTextAndCheck(LocaleController.getString(R.string.AskBeforeCalling), NekoConfig.askBeforeCall, divider);
                    } else if (position == accentAsNotificationColorRow) {
                        textCell.setTextAndCheck(LocaleController.getString(R.string.AccentAsNotificationColor), NekoConfig.accentAsNotificationColor, divider);
                    } else if (position == silenceNonContactsRow) {
                        textCell.setTextAndCheck(LocaleController.getString(R.string.SilenceNonContacts), NekoConfig.silenceNonContacts, divider);
                    } else if (position == autoTranslateRow) {
                        textCell.setTextAndValueAndCheck(LocaleController.getString(R.string.AutoTranslate), LocaleController.getString(R.string.AutoTranslateAbout), NekoConfig.autoTranslate, true, divider);
                    } else if (position == showOriginalRow) {
                        textCell.setTextAndCheck(LocaleController.getString(R.string.TranslatorShowOriginal), NekoConfig.showOriginal, divider);
                    } else if (position == hideStoriesRow) {
                        textCell.setTextAndCheck(LocaleController.getString(R.string.HideStories), NekoConfig.hideStories, divider);
                    }
                    break;
                }
                case TYPE_HEADER: {
                    HeaderCell headerCell = (HeaderCell) holder.itemView;
                    if (position == generalRow) {
                        headerCell.setText(LocaleController.getString(R.string.General));
                    } else if (position == connectionRow) {
                        headerCell.setText(LocaleController.getString(R.string.Connection));
                    } else if (position == notificationRow) {
                        headerCell.setText(LocaleController.getString(R.string.Notifications));
                    } else if (position == translatorRow) {
                        headerCell.setText(LocaleController.getString(R.string.Translator));
                    }
                    break;
                }
                case TYPE_INFO_PRIVACY: {
                    TextInfoPrivacyCell cell = (TextInfoPrivacyCell) holder.itemView;
                    if (position == general2Row) {
                        cell.setText(LocaleController.getString(R.string.IdTypeAbout));
                    } else if (position == notification2Row) {
                        cell.setText(LocaleController.getString(R.string.SilenceNonContactsAbout));
                    } else if (position == translator2Row) {
                        cell.setText(LocaleController.getString(R.string.TranslateMessagesInfo1));
                    }
                    break;
                }
            }
        }

        @Override
        public int getItemViewType(int position) {
            if (position == connection2Row) {
                return TYPE_SHADOW;
            } else if (position == nameOrderRow || position == idTypeRow || position == translatorTypeRow ||
                    position == translatorExternalAppRow ||
                    (position >= translationProviderRow && position <= doNotTranslateRow)) {
                return TYPE_SETTINGS;
            } else if (position == ipv6Row || position == autoTranslateRow ||
                    (position > generalRow && position < nameOrderRow) ||
                    (position > notificationRow && position < notification2Row) ||
                    position == showOriginalRow) {
                return TYPE_CHECK;
            } else if (position == generalRow || position == connectionRow || position == notificationRow ||
                    position == translatorRow) {
                return TYPE_HEADER;
            } else if (position == general2Row || position == notification2Row || position == translator2Row) {
                return TYPE_INFO_PRIVACY;
            }
            return TYPE_SETTINGS;
        }
    }
}
