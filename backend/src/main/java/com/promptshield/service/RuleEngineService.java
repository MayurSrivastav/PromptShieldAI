package com.promptshield.service;

import com.promptshield.model.Rule;
import com.promptshield.repository.RuleRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

@Service
public class RuleEngineService {

    @Autowired
    private RuleRepository ruleRepository;

    private static final Map<Character, Character> LEET = new HashMap<>();
    static {
        LEET.put('0', 'o'); LEET.put('1', 'i'); LEET.put('3', 'e');
        LEET.put('4', 'a'); LEET.put('5', 's'); LEET.put('7', 't');
        LEET.put('8', 'b'); LEET.put('@', 'a'); LEET.put('$', 's');
    }

    public String checkPrompt(String prompt) {
        String text = " " + normalize(prompt) + " ";

        List<Rule> activeRules = ruleRepository.findByIsActiveTrue();
        for (Rule rule : activeRules) {
            String keyword = normalize(rule.getKeyword());
            if (keyword.isEmpty()) continue;
            if (text.contains(" " + keyword + " ")) {
                return "BLOCKED - Contains banned keyword: " + rule.getKeyword()
                    + " [" + rule.getCategory() + " - " + rule.getSeverity() + "]";
            }
        }
        return "ALLOWED";
    }

    // lowercase, undo leetspeak, turn symbols into spaces, collapse repeats
    private String normalize(String input) {
        if (input == null) return "";
        StringBuilder sb = new StringBuilder();
        for (char c : input.toLowerCase().toCharArray()) {
            char m = LEET.getOrDefault(c, c);
            sb.append(Character.isLetterOrDigit(m) ? m : ' ');
        }
        String spaced = sb.toString().replaceAll("\\s+", " ").trim();

        StringBuilder out = new StringBuilder();
        char last = '\0';
        int run = 0;
        for (char c : spaced.toCharArray()) {
            if (c == last) { run++; if (run >= 2) continue; } else { run = 0; }
            out.append(c);
            last = c;
        }
        return out.toString();
    }
}