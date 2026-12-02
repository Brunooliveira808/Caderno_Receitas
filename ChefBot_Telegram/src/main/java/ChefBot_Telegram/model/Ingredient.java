package ChefBot_Telegram.model;

import java.util.Objects;

public class Ingredient {

    private String name;
    private String quantity;
    private String unit;
    private String notes;

    public Ingredient() {}

    public Ingredient(String name, String quantity, String unit, String notes) {
        this.name = name;
        this.quantity = quantity;
        this.unit = unit;
        this.notes = notes;
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getQuantity() { return quantity; }
    public void setQuantity(String quantity) { this.quantity = quantity; }

    public String getUnit() { return unit; }
    public void setUnit(String unit) { this.unit = unit; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Ingredient that)) return false;
        return Objects.equals(name, that.name)
            && Objects.equals(quantity, that.quantity)
            && Objects.equals(unit, that.unit)
            && Objects.equals(notes, that.notes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, quantity, unit, notes);
    }
}
