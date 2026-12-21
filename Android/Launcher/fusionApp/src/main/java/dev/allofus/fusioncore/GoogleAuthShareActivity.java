package dev.allofus.fusioncore;

import android.content.Intent;
import android.net.Uri;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Supernova: receives the Among Us account page through the browser's Share menu, for browsers
 * where the sign-in tab's toolbar button is missing or goes unnoticed. The shared text is only
 * searched for the account page address; {@link dev.allofus.fusioncore.tools.GoogleAuth#handleReturn}
 * then applies the same checks as for the toolbar button.
 */
public class GoogleAuthShareActivity extends GoogleAuthReturnActivity {
    private static final Pattern ACCOUNT_PAGE = Pattern.compile("https://accounts\\.innersloth\\.com/[^\\s\"'<>]*");

    @Override
    protected Uri returnedAddress() {
        Intent intent = getIntent();
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) {
            return null;
        }
        CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (text == null) {
            return null;
        }
        Matcher matcher = ACCOUNT_PAGE.matcher(text);
        return matcher.find() ? Uri.parse(matcher.group()) : null;
    }
}
