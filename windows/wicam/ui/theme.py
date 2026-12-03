"""Dark theme: black/charcoal surfaces, subtle blue accent, rounded cards."""

BLACK = "#0A0A0B"
CHARCOAL = "#151619"
CHARCOAL_ELEVATED = "#1E2024"
BORDER = "#2A2D33"
BLUE = "#3B82F6"
BLUE_DIM = "#1D4ED8"
TEXT = "#F5F6F8"
TEXT_SECONDARY = "#9BA1AC"
GREEN = "#22C55E"
RED = "#EF4444"
AMBER = "#F59E0B"

STYLESHEET = f"""
QMainWindow, QWidget {{
    background-color: {BLACK};
    color: {TEXT};
    font-family: "Segoe UI", "Inter", sans-serif;
    font-size: 13px;
}}

QFrame#Card {{
    background-color: {CHARCOAL};
    border: 1px solid {BORDER};
    border-radius: 14px;
}}

QLabel#Title {{
    font-size: 20px;
    font-weight: 600;
}}
QLabel#SectionTitle {{
    font-size: 14px;
    font-weight: 600;
    color: {TEXT};
}}
QLabel#Secondary {{
    color: {TEXT_SECONDARY};
}}
QLabel#Mono {{
    font-family: "Consolas", "Menlo", monospace;
    color: {BLUE};
}}

QPushButton {{
    background-color: {CHARCOAL_ELEVATED};
    border: 1px solid {BORDER};
    border-radius: 10px;
    padding: 8px 14px;
    color: {TEXT};
}}
QPushButton:hover {{ border-color: {BLUE}; }}
QPushButton:disabled {{ color: {TEXT_SECONDARY}; border-color: {BORDER}; }}

QPushButton#Primary {{
    background-color: {BLUE};
    border: none;
    color: white;
    font-weight: 600;
}}
QPushButton#Primary:hover {{ background-color: {BLUE_DIM}; }}
QPushButton#Danger {{
    background-color: {RED};
    border: none;
    color: white;
    font-weight: 600;
}}

QLineEdit, QComboBox, QSpinBox {{
    background-color: {CHARCOAL_ELEVATED};
    border: 1px solid {BORDER};
    border-radius: 8px;
    padding: 6px 8px;
    color: {TEXT};
    selection-background-color: {BLUE};
}}
QLineEdit:focus, QComboBox:focus, QSpinBox:focus {{ border-color: {BLUE}; }}

QComboBox QAbstractItemView {{
    background-color: {CHARCOAL_ELEVATED};
    border: 1px solid {BORDER};
    selection-background-color: {BLUE};
    color: {TEXT};
}}

QListWidget {{
    background-color: {CHARCOAL_ELEVATED};
    border: 1px solid {BORDER};
    border-radius: 8px;
    padding: 4px;
}}
QListWidget::item {{ padding: 8px; border-radius: 6px; }}
QListWidget::item:selected {{ background-color: {BLUE}; color: white; }}

QCheckBox {{ color: {TEXT}; spacing: 8px; }}

QScrollBar:vertical {{
    background: {BLACK}; width: 10px; margin: 0;
}}
QScrollBar::handle:vertical {{ background: {BORDER}; border-radius: 5px; min-height: 30px; }}
QScrollBar::add-line, QScrollBar::sub-line {{ height: 0; }}
"""
