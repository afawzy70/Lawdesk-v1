package com.lawdesk.proceedings;

import java.util.LinkedHashSet;
import java.util.List;

import com.lawdesk.api.BusinessRuleException;

/**
 * The capacity of the authority in a stage (LD-076). It belongs to the stage: an appeal opens a new stage with its own
 * capacity and never changes the one of the stage it attacks. First instance: plaintiff, defendant or intervening party;
 * appeal: appellant and/or appellee (both at once for a cross appeal); cassation: petitioner or respondent.
 */
public enum AuthorityCapacity {
    PLAINTIFF(Stage.FIRST_INSTANCE),
    DEFENDANT(Stage.FIRST_INSTANCE),
    INTERVENER(Stage.FIRST_INSTANCE),
    APPELLANT(Stage.APPEAL),
    APPELLEE(Stage.APPEAL),
    PETITIONER(Stage.CASSATION),
    RESPONDENT(Stage.CASSATION);

    static final String RULE = "CAPACITY_NOT_FOR_STAGE";

    private final Stage stage;

    AuthorityCapacity(Stage stage) {
        this.stage = stage;
    }

    /** The capacities as recorded: null when none was given, otherwise distinct and all of this stage. */
    static List<String> checked(Stage stage, List<String> given) {
        if (given == null || given.isEmpty()) {
            return null;
        }
        LinkedHashSet<String> distinct = new LinkedHashSet<>(given);
        int most = stage == Stage.APPEAL ? 2 : 1;
        if (distinct.size() > most) {
            throw new BusinessRuleException(RULE, "a " + stage + " stage takes at most " + most + " capacity(ies) of the authority");
        }
        for (String name : distinct) {
            AuthorityCapacity capacity;
            try {
                capacity = valueOf(name);
            } catch (IllegalArgumentException e) {
                throw new BusinessRuleException(RULE, name + " is not a capacity of the authority");
            }
            if (capacity.stage != stage) {
                throw new BusinessRuleException(RULE, name + " is not a capacity in " + stage);
            }
        }
        return List.copyOf(distinct);
    }
}
