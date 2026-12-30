package com.cmo2.assets.sms;

import com.cmo2.integrations.gohighlevel.GhlCustomValues;
import com.cmo2.integrations.gohighlevel.GhlCustomValues.Slot;
import com.cmo2.integrations.gohighlevel.GhlMedia;
import com.cmo2.integrations.gohighlevel.GhlVoice;
import com.cmo2.integrations.gohighlevel.capability.Actor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Where approved SMS texts go in GHL: the customer's custom values when the connection reaches a
 * real sub-account, otherwise a demo that simulates them so the screens work end to end.
 */
@Component
public class SmsChannels {

    /** The customer's custom values and SMS numbers. */
    public interface SmsChannel {
        boolean live();

        List<Slot> slots(Long companyId);

        Slot create(Long companyId, String name, String value, String approvalRef);

        /** {@code name} is the slot's current name: GHL refuses an update without it. */
        void update(Long companyId, String id, String name, String value, String approvalRef);

        /** Numbers that can send texts, as shown to the owner. */
        List<String> smsNumbers(Long companyId);
    }

    private final GhlMedia media;
    private final GhlCustomValues values;
    private final GhlVoice voice;

    public SmsChannels(GhlMedia media, GhlCustomValues values, GhlVoice voice) {
        this.media = media;
        this.values = values;
        this.voice = voice;
    }

    public SmsChannel forCompany(Long companyId) {
        return media.live(companyId) ? new Live(values, voice) : DEMO;
    }

    private record Live(GhlCustomValues v, GhlVoice voice) implements SmsChannel {
        public boolean live() { return true; }
        public List<Slot> slots(Long c) { return v.slots(c, Actor.HUMAN); }
        public Slot create(Long c, String name, String value, String ref) { return v.create(c, name, value, Actor.HUMAN, ref); }
        public void update(Long c, String id, String name, String value, String ref) { v.update(c, id, name, value, Actor.HUMAN, ref); }
        public List<String> smsNumbers(Long c) { return voice.smsNumbers(c).stream().map(o -> o.name()).toList(); }
    }

    static final SmsChannel DEMO = new SmsChannel() {
        public boolean live() { return false; }
        public List<Slot> slots(Long c) { return List.of(); }
        public Slot create(Long c, String name, String value, String ref) {
            String key = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
            return new Slot("demo-cv-" + UUID.randomUUID().toString().substring(0, 8), name, "{{ custom_values." + key + " }}", value);
        }
        public void update(Long c, String id, String name, String value, String ref) {}
        public List<String> smsNumbers(Long c) { return List.of("+15555550100 (Main line, demo)"); }
    };
}
