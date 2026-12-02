package ChefBot_Telegram.model;

import java.util.Objects;

public class Instruction {

    private Integer stepNumber;
    private String instructionText;

    public Instruction() {}

    public Instruction(Integer stepNumber, String instructionText) {
        this.stepNumber = stepNumber;
        this.instructionText = instructionText;
    }

    public Integer getStepNumber() { return stepNumber; }
    public void setStepNumber(Integer stepNumber) { this.stepNumber = stepNumber; }

    public String getInstructionText() { return instructionText; }
    public void setInstructionText(String instructionText) { this.instructionText = instructionText; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Instruction that)) return false;
        return Objects.equals(stepNumber, that.stepNumber)
            && Objects.equals(instructionText, that.instructionText);
    }

    @Override
    public int hashCode() {
        return Objects.hash(stepNumber, instructionText);
    }
}
