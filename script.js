
const $ = id => document.getElementById(id);

function on(id, event, callback) {
  const element = $(id);
  if (element) element.addEventListener(event, callback);
}

function safeGet(key, fallback = null) {
  try {
    const value = localStorage.getItem(key);
    return value === null ? fallback : value;
  } catch {
    return fallback;
  }
}

function safeSet(key, value) {
  try {
    localStorage.setItem(key, value);
  } catch {}
}

const display = $("display");

function appendValue(value) {
  if (!display) return;
  if (display.value === "Error") display.value = "";
  display.value += value;
}

function clearDisplay() {
  if (display) display.value = "";
}

function deleteLast() {
  if (display) display.value = display.value.slice(0, -1);
}

function evaluateExpression(expression) {
  if (!/^[0-9+\-*/.%() ]+$/.test(expression.replace(/\*\*/g, ""))) {
    throw new Error("Invalid input");
  }

  expression = expression.replace(/(\d+(?:\.\d+)?)%/g, "($1/100)");

  const result = Function('"use strict"; return (' + expression + ')')();

  if (!Number.isFinite(result)) {
    throw new Error("Invalid calculation");
  }

  return result;
}

// Calculation History
let calculationHistory = [];

try {
  calculationHistory = JSON.parse(
    safeGet("calculatorHistory", "[]")
  ) || [];
  if (!Array.isArray(calculationHistory)) calculationHistory = [];
} catch {
  calculationHistory = [];
}

function saveHistory() {
  safeSet("calculatorHistory", JSON.stringify(calculationHistory));
}

function showHistory() {
  const historyList = $("historyList");
  if (!historyList) return;

  historyList.innerHTML = "";

  calculationHistory.forEach(function(item) {
    const li = document.createElement("li");
    li.textContent = item;
    li.style.cursor = "pointer";

    li.addEventListener("click", function() {
      const result = item.split(" = ").pop();
      if (display) display.value = result;
    });

    historyList.appendChild(li);
  });
}

function addToHistory(expression, result) {
  calculationHistory.unshift(expression + " = " + result);
  calculationHistory = calculationHistory.slice(0, 30);
  saveHistory();
  showHistory();
}

// Previous Answer
let lastAnswer = "0";

function calculate() {
  if (!display) return;

  try {
    const expression = display.value;
    const result = evaluateExpression(expression);
    const answer = String(Number(result.toPrecision(12)));

    display.value = answer;
    lastAnswer = answer;
    addToHistory(expression, answer);
  } catch {
    display.value = "Error";
  }
}

function getCurrentNumber() {
  if (!display) return null;
  const match = display.value.match(/-?\d*\.?\d+$/);
  return match ? Number(match[0]) : null;
}

function replaceCurrentNumber(number) {
  if (!display) return;
  display.value = display.value.replace(/-?\d*\.?\d+$/, String(number));
}

function squareRoot() {
  const number = getCurrentNumber();
  if (number === null || number < 0) return;
  replaceCurrentNumber(Math.sqrt(number));
}

function squareNumber() {
  const number = getCurrentNumber();
  if (number === null) return;
  replaceCurrentNumber(number * number);
}

function reciprocal() {
  const number = getCurrentNumber();
  if (number === null || number === 0) return;
  replaceCurrentNumber(1 / number);
}

function toggleSign() {
  const number = getCurrentNumber();
  if (number === null) return;
  replaceCurrentNumber(-number);
}

// Memory Calculator
let memoryValue = 0;

function insertPi() {
  if (!display) return;
  const pi = String(Math.PI);

  if (display.value === "0" || display.value === "Error" || display.value === "") {
    display.value = pi;
  } else {
    display.value += pi;
  }
}

function insertEuler() {
  if (!display) return;
  const e = String(Math.E);

  if (display.value === "0" || display.value === "Error" || display.value === "") {
    display.value = e;
  } else {
    display.value += e;
  }
}

function calculateFactorial() {
  const number = getCurrentNumber();

  if (number === null || number < 0 || !Number.isInteger(number) || number > 170) {
    if (display) display.value = "Error";
    return;
  }

  let result = 1;
  for (let i = 2; i <= number; i++) result *= i;
  replaceCurrentNumber(result);
}

// Scientific Calculator
let angleMode = "DEG";

function applyScientificFunction(fn) {
  const number = getCurrentNumber();
  if (number === null) return;

  const result = fn(number);

  if (!Number.isFinite(result)) {
    if (display) display.value = "Error";
    return;
  }

  replaceCurrentNumber(Number(result.toPrecision(12)));
}

// Length Converter
function convertLength() {
  const input = parseFloat($("lengthInput")?.value);
  const from = $("lengthFrom")?.value;
  const to = $("lengthTo")?.value;
  const resultBox = $("lengthResult");

  if (!resultBox) return;

  const units = {
    meter: 1, kilometer: 1000, centimeter: 0.01,
    millimeter: 0.001, mile: 1609.344,
    foot: 0.3048, inch: 0.0254
  };

  if (isNaN(input)) {
    resultBox.innerText = "Please enter a value";
    return;
  }

  if (!units[from] || !units[to]) return;

  const result = input * units[from] / units[to];
  resultBox.innerText = "Result: " + Number(result.toFixed(6));
}

// Weight Converter
function convertWeight() {
  const input = parseFloat($("weightInput")?.value);
  const from = $("weightFrom")?.value;
  const to = $("weightTo")?.value;
  const resultBox = $("weightResult");

  if (!resultBox) return;

  const units = {
    kg: 1, g: 0.001, mg: 0.000001,
    lb: 0.45359237, oz: 0.028349523125
  };

  if (isNaN(input)) {
    resultBox.innerText = "Please enter a value";
    return;
  }

  if (!units[from] || !units[to]) return;

  const result = input * units[from] / units[to];
  resultBox.innerText = "Result: " + Number(result.toFixed(6));
}

// Currency Converter
async function convertCurrency() {
  const amount = parseFloat($("currencyAmount")?.value);
  const from = $("currencyFrom")?.value;
  const to = $("currencyTo")?.value;
  const resultBox = $("currencyResult");
  const rateBox = $("currencyRate");

  if (!resultBox || !rateBox) return;

  if (isNaN(amount) || amount < 0) {
    resultBox.innerText = "Please enter a valid amount";
    rateBox.innerText = "";
    return;
  }

  resultBox.innerText = "Converting...";
  rateBox.innerText = "Fetching latest exchange rate...";

  try {
    const response = await fetch(
      `https://open.er-api.com/v6/latest/${encodeURIComponent(from)}`
    );

    if (!response.ok) throw new Error("Network error");

    const data = await response.json();

    if (data.result !== "success" || !data.rates[to]) {
      throw new Error("Exchange rate unavailable");
    }

    const rate = data.rates[to];
    const result = amount * rate;

    resultBox.innerText =
      `${amount} ${from} = ${result.toLocaleString("en-US", {
        maximumFractionDigits: 4
      })} ${to}`;

    rateBox.innerText =
      `1 ${from} = ${rate.toLocaleString("en-US")} ${to}`;

  } catch {
    resultBox.innerText = "Unable to get exchange rates.";
    rateBox.innerText = "Please check your internet and try again.";
  }
}

// Area Converter
function convertArea() {
  const amount = parseFloat($("areaInput")?.value);
  const from = $("areaFrom")?.value;
  const to = $("areaTo")?.value;
  const resultBox = $("areaResult");

  if (!resultBox) return;

  const units = {
    sqm: 1, sqkm: 1000000, sqft: 0.09290304,
    sqin: 0.00064516, acre: 4046.8564224, hectare: 10000
  };

  if (isNaN(amount) || amount < 0) {
    resultBox.innerText = "Please enter a valid area";
    return;
  }

  if (!units[from] || !units[to]) return;

  const result = amount * units[from] / units[to];

  resultBox.innerText =
    `Result: ${result.toLocaleString("en-US", {
      maximumFractionDigits: 6
    })} ${to}`;
}

// Volume Converter
function convertVolume() {
  const amount = parseFloat($("volumeInput")?.value);
  const from = $("volumeFrom")?.value;
  const to = $("volumeTo")?.value;
  const resultBox = $("volumeResult");

  if (!resultBox) return;

  const units = {
    liter: 1, ml: 0.001, m3: 1000,
    cm3: 0.001, gallon: 3.785411784, ft3: 28.316846592
  };

  if (isNaN(amount) || amount < 0) {
    resultBox.innerText = "Please enter a valid volume";
    return;
  }

  if (!units[from] || !units[to]) return;

  const result = amount * units[from] / units[to];

  resultBox.innerText =
    `Result: ${result.toLocaleString("en-US", {
      maximumFractionDigits: 6
    })} ${to}`;
}

// Initialize page controls after HTML is ready
function initializeApp() {
  const buttons = document.querySelector(".buttons");
  const soundToggle = $("soundToggle");
  const themeToggle = $("themeToggle");
  const buttonSound = new Audio(
    "https://actions.google.com/sounds/v1/cartoon/pop.ogg"
  );

  let soundEnabled = safeGet("calculatorSound", "on") !== "off";
  buttonSound.muted = !soundEnabled;

  function updateSoundButton() {
    if (!soundToggle) return;
    soundToggle.textContent = soundEnabled ? "🔊 Sound On" : "🔇 Sound Off";
  }

  // Calculator buttons
  if (buttons) {
    buttons.addEventListener("click", function(event) {
      const button = event.target.closest("button");
      if (!button) return;

      const value = button.dataset.value;
      const action = button.dataset.action;

      if (value !== undefined) {
        appendValue(value);
      } else {
        switch (action) {
          case "answer": if (display) display.value = lastAnswer; break;
          case "clear": clearDisplay(); break;
          case "delete": deleteLast(); break;
          case "calculate": calculate(); break;
          case "sqrt": squareRoot(); break;
          case "square": squareNumber(); break;
          case "reciprocal": reciprocal(); break;
          case "sign": toggleSign(); break;
          case "sin":
            applyScientificFunction(n =>
              Math.sin(angleMode === "DEG" ? n * Math.PI / 180 : n)
            );
            break;
          case "cos":
            applyScientificFunction(n =>
              Math.cos(angleMode === "DEG" ? n * Math.PI / 180 : n)
            );
            break;
          case "tan":
            applyScientificFunction(n =>
              Math.tan(angleMode === "DEG" ? n * Math.PI / 180 : n)
            );
            break;
          case "log": applyScientificFunction(Math.log10); break;
          case "ln": applyScientificFunction(Math.log); break;
          case "pi": insertPi(); break;
          case "e": insertEuler(); break;
          case "power": appendValue("**"); break;
          case "factorial": calculateFactorial(); break;
        }
      }

      if (soundEnabled) {
        buttonSound.currentTime = 0;
        buttonSound.play().catch(() => {});
      }
    });
  }

  // Memory buttons
  on("memoryAdd", "click", function() {
    const number = getCurrentNumber();
    if (number !== null) memoryValue += number;
  });

  on("memorySubtract", "click", function() {
    const number = getCurrentNumber();
    if (number !== null) memoryValue -= number;
  });

  on("memoryRecall", "click", function() {
    if (display) display.value = String(memoryValue);
  });

  on("memoryClear", "click", function() {
    memoryValue = 0;
  });

  // DEG / RAD
  on("angleMode", "click", function() {
    angleMode = angleMode === "DEG" ? "RAD" : "DEG";
    $("angleMode").textContent = angleMode;
  });

  // Standard / Scientific modes
  const standardPanel = $("standardPanel");
  const scientificPanel = $("scientificPanel");

  if (standardPanel && scientificPanel) {
    standardPanel.style.display = "grid";
    scientificPanel.style.display = "none";
    scientificPanel.hidden = false;
  }

  on("standardMode", "click", function() {
    if (standardPanel && scientificPanel) {
      standardPanel.style.display = "grid";
      scientificPanel.style.display = "none";
    }
  });

  on("scientificMode", "click", function() {
    if (standardPanel && scientificPanel) {
      standardPanel.style.display = "none";
      scientificPanel.style.display = "grid";
    }
  });

  // History
  on("clearHistory", "click", function() {
    calculationHistory = [];
    saveHistory();
    showHistory();
  });

  showHistory();

  // Keyboard controls
  if (display) {
    document.addEventListener("keydown", function(event) {
      if (event.key === "Enter" || event.key === "=") {
        event.preventDefault();
        calculate();
      } else if (event.key === "Escape") {
        clearDisplay();
      } else if (event.key === "Backspace") {
        deleteLast();
      }
    });
  }

  // Theme
  const savedTheme = safeGet("calculatorTheme");

  if (savedTheme === "light") {
    document.body.classList.add("light-mode");
    if (themeToggle) themeToggle.textContent = "🌙 Dark Mode";
  }

  on("themeToggle", "click", function() {
    document.body.classList.toggle("light-mode");

    if (document.body.classList.contains("light-mode")) {
      themeToggle.textContent = "🌙 Dark Mode";
      safeSet("calculatorTheme", "light");
    } else {
      themeToggle.textContent = "☀️ Light Mode";
      safeSet("calculatorTheme", "dark");
    }
  });

  // Copy Result
  on("copyResult", "click", async function() {
    if (!display) return;

    const copyButton = $("copyResult");

    try {
      await navigator.clipboard.writeText(display.value);
      copyButton.textContent = "✅ Copied!";
    } catch {
      copyButton.textContent = "❌ Copy Failed";
    }

    setTimeout(function() {
      copyButton.textContent = "📋 Copy Result";
    }, 2000);
  });

  // Sound toggle
  updateSoundButton();

  on("soundToggle", "click", function() {
    soundEnabled = !soundEnabled;
    buttonSound.muted = !soundEnabled;

    safeSet("calculatorSound", soundEnabled ? "on" : "off");
    updateSoundButton();
  });

  // Export History
  on("exportHistory", "click", function() {
    const historyText = calculationHistory.join("\n");
    const file = new Blob([historyText], { type: "text/plain" });
    const url = URL.createObjectURL(file);
    const link = document.createElement("a");

    link.href = url;
    link.download = "Calculator-History.txt";
    link.click();

    URL.revokeObjectURL(url);
  });

  // Percentage Calculator
  on("calculatePercentage", "click", function() {
    const number = $("percentNumber");
    const percentage = $("percentValue");
    const result = $("percentageResult");

    if (!number || !percentage || !result) return;

    if (number.value === "" || percentage.value === "") {
      result.textContent = "Please enter both numbers";
      return;
    }

    result.textContent =
      "Result: " + Number(((Number(number.value) * Number(percentage.value)) / 100).toFixed(8));
  });

  // Discount Calculator
  on("calculateDiscount", "click", function() {
    const priceInput = $("originalPrice");
    const discountInput = $("discountPercent");
    const savedBox = $("discountAmount");
    const finalBox = $("finalPrice");

    if (!priceInput || !discountInput || !savedBox || !finalBox) return;

    const price = Number(priceInput.value);
    const discount = Number(discountInput.value);

    if (priceInput.value === "" || discountInput.value === "") {
      savedBox.textContent = "Please enter both values";
      finalBox.textContent = "";
      return;
    }

    if (price < 0 || discount < 0 || discount > 100) {
      savedBox.textContent = "Enter valid values (0–100% discount)";
      finalBox.textContent = "";
      return;
    }

    const saved = price * discount / 100;
    savedBox.textContent = "Discount: " + Number(saved.toFixed(2));
    finalBox.textContent = "Final Price: " + Number((price - saved).toFixed(2));
  });

  // Tip Calculator
  on("calculateTip", "click", function() {
    const billInput = $("billAmount");
    const percentInput = $("tipPercent");
    const tipBox = $("tipAmount");
    const totalBox = $("totalBill");

    if (!billInput || !percentInput || !tipBox || !totalBox) return;

    const bill = Number(billInput.value);
    const percent = Number(percentInput.value);

    if (billInput.value === "" || percentInput.value === "") {
      tipBox.textContent = "Please enter both values";
      totalBox.textContent = "";
      return;
    }

    if (bill < 0 || percent < 0) {
      tipBox.textContent = "Please enter valid values";
      totalBox.textContent = "";
      return;
    }

    const tip = bill * percent / 100;
    tipBox.textContent = "Tip: " + Number(tip.toFixed(2));
    totalBox.textContent = "Total Bill: " + Number((bill + tip).toFixed(2));
  });

  // BMI Calculator
  on("calculateBMI", "click", function() {
    const weightInput = $("weight");
    const heightInput = $("height");
    const result = $("bmiResult");
    const categoryBox = $("bmiCategory");

    if (!weightInput || !heightInput || !result || !categoryBox) return;

    const weight = Number(weightInput.value);
    const height = Number(heightInput.value);

    if (weightInput.value === "" || heightInput.value === "") {
      result.textContent = "Please enter weight and height";
      categoryBox.textContent = "";
      return;
    }

    if (weight <= 0 || height <= 0) {
      result.textContent = "Please enter valid values";
      categoryBox.textContent = "";
      return;
    }

    const bmi = weight / ((height / 100) ** 2);

    let category = "";
    if (bmi < 18.5) category = "Underweight";
    else if (bmi < 25) category = "Normal Weight";
    else if (bmi < 30) category = "Overweight";
    else category = "Obesity";

    result.textContent = "BMI: " + bmi.toFixed(1);
    categoryBox.textContent = "Category: " + category;
  });

  // Age Calculator
  on("calculateAge", "click", function() {
    const birthDate = $("birthDate");
    const result = $("ageResult");

    if (!birthDate || !result) return;

    if (birthDate.value === "") {
      result.textContent = "Please select your date of birth";
      return;
    }

    const today = new Date();
    const dob = new Date(birthDate.value + "T00:00:00");

    if (dob > today) {
      result.textContent = "Date of birth cannot be in the future";
      return;
    }

    let years = today.getFullYear() - dob.getFullYear();
    let months = today.getMonth() - dob.getMonth();
    let days = today.getDate() - dob.getDate();

    if (days < 0) {
      months--;
      days += new Date(today.getFullYear(), today.getMonth(), 0).getDate();
    }

    if (months < 0) {
      years--;
      months += 12;
    }

    result.textContent =
      "Your Age: " + years + " Years, " + months + " Months, " + days + " Days";
  });

  // Loan Calculator
  on("calculateLoan", "click", function() {
    const amountInput = $("loanAmount");
    const rateInput = $("interestRate");
    const yearsInput = $("loanYears");
    const monthlyBox = $("monthlyPayment");
    const totalBox = $("totalPayment");
    const interestBox = $("totalInterest");

    if (!amountInput || !rateInput || !yearsInput ||
        !monthlyBox || !totalBox || !interestBox) return;

    const principal = Number(amountInput.value);
    const annualRate = Number(rateInput.value);
    const years = Number(yearsInput.value);

    if (amountInput.value === "" || rateInput.value === "" || yearsInput.value === "") {
      monthlyBox.textContent = "Please enter all values";
      totalBox.textContent = "";
      interestBox.textContent = "";
      return;
    }

    if (principal <= 0 || annualRate < 0 || years <= 0) {
      monthlyBox.textContent = "Please enter valid values";
      totalBox.textContent = "";
      interestBox.textContent = "";
      return;
    }

    const monthlyRate = annualRate / 100 / 12;
    const payments = years * 12;

    const monthly = monthlyRate === 0
      ? principal / payments
      : principal * monthlyRate / (1 - Math.pow(1 + monthlyRate, -payments));

    const total = monthly * payments;

    monthlyBox.textContent = "Monthly Payment: " + monthly.toFixed(2);
    totalBox.textContent = "Total Payment: " + total.toFixed(2);
    interestBox.textContent = "Total Interest: " + (total - principal).toFixed(2);
  });

  // Temperature Converter
  on("convertTemperature", "click", function() {
    const valueInput = $("temperatureValue");
    const typeInput = $("temperatureType");
    const resultBox = $("temperatureResult");

    if (!valueInput || !typeInput || !resultBox) return;

    if (valueInput.value === "") {
      resultBox.textContent = "Please enter temperature";
      return;
    }

    const temperature = Number(valueInput.value);
    const result = typeInput.value === "CtoF"
      ? temperature * 9 / 5 + 32
      : (temperature - 32) * 5 / 9;

    resultBox.textContent = typeInput.value === "CtoF"
      ? "Result: " + Number(result.toFixed(2)) + " °F"
      : "Result: " + Number(result.toFixed(2)) + " °C";
  });

  // Professional Settings Panel
  on("settingsBtn", "click", function() {
    const settingsPanel = $("settingsPanel");
    if (settingsPanel) settingsPanel.classList.toggle("active");
  });
}

if (document.readyState === "loading") {
  document.addEventListener("DOMContentLoaded", initializeApp);
} else {
  initializeApp();
}
