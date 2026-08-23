// Command slo implements the SLI / SLO / error-budget math over a simulated
// 30-day window. Each day produces total requests and failures (seeded;
// mostly healthy at ~0.01–0.1% errors, plus one bad day at ~5%), and the
// program tracks daily availability (the SLI), the 30-day rolling
// availability against a 99.9% SLO, how many error-budget minutes each day
// consumes, and the remaining budget. When the bad day blows the budget,
// the SRE policy kicks in: stop releases, fix reliability first.
package main

import (
	"fmt"
	"math/rand"
)

const (
	days           = 30
	requestsPerDay = 1_000_000
	sloPercent     = 99.9 // the SLO we commit to: 99.9% availability
	badDay         = 17   // one day with ~5% errors
)

// monthMinutes = 30 days * 24h * 60min = 43,200 minutes.
// Error budget = (100% - SLO) of that = 0.1% -> 43.2 minutes per month.
const (
	monthMinutes  = days * 24 * 60
	budgetMinutes = (100 - sloPercent) / 100 * monthMinutes // 43.2 min
	dailyAllow    = budgetMinutes / days                    // 1.44 min/day
)

type day struct {
	num          int
	requests     int
	failures     int
	availability float64 // daily SLI, 0..1
	budgetUsed   float64 // error-budget minutes consumed this day
	remaining    float64 // budget minutes left after this day
	note         string
}

func main() {
	rng := rand.New(rand.NewSource(7))
	fmt.Println("== SLI / SLO / Error Budget over a 30-day window ==")
	fmt.Printf("SLO target      : %.1f%% availability\n", sloPercent)
	fmt.Printf("Error budget    : 100%% - %.1f%% = %.1f%% of %d min/month = %.1f min/month\n",
		sloPercent, 100-sloPercent, monthMinutes, budgetMinutes)
	fmt.Printf("Daily allowance : %.2f min/day  (%.1f min / %d days)\n", dailyAllow, budgetMinutes, days)
	fmt.Println("Requests/day    : 1,000,000 (fixed)")

	// Simulate the 30 days. Mostly healthy (0.01%–0.1% failures), one bad day.
	daysLog := make([]day, 0, days)
	totalReq, totalFail := 0, 0
	remaining := budgetMinutes
	exhaustedDay := 0
	for d := 1; d <= days; d++ {
		var failRate float64
		note := ""
		if d == badDay {
			failRate = 0.05 // ~5% failures: a genuine outage
			note = "BAD DAY"
		} else {
			failRate = 0.0001 + rng.Float64()*0.0009 // 0.01%–0.1%
		}
		failures := int(failRate * requestsPerDay)
		sli := 1 - float64(failures)/requestsPerDay // daily availability (the SLI)
		used := (1 - sli) * 24 * 60                 // full minutes of "downtime" this day consumes
		remaining -= used
		if remaining < 0 {
			remaining = 0
		}
		if remaining == 0 && exhaustedDay == 0 {
			exhaustedDay = d
			note += " *BUDGET EXHAUSTED*"
		}
		daysLog = append(daysLog, day{d, requestsPerDay, failures, sli, used, remaining, note})
		totalReq += requestsPerDay
		totalFail += failures
	}

	// Per-day table — a representative subset (healthy bookends + the bad day).
	fmt.Println()
	fmt.Println("Day | Failures | Availability | Budget used | Remaining | Note")
	fmt.Println("----+----------+--------------+-------------+-----------+-------------------")
	printRow := func(d day) {
		fmt.Printf("%3d | %8d | %8.4f%%    | %7.2f min | %7.2f min | %s\n",
			d.num, d.failures, d.availability*100, d.budgetUsed, d.remaining, d.note)
	}
	for i := 0; i < 3; i++ {
		printRow(daysLog[i])
	}
	fmt.Println("... | (24 healthy days omitted — each spends ~0.7–1.4 min of budget) | ...")
	printRow(daysLog[badDay-1])
	fmt.Println("... | (healthy days 18–28 omitted)                                   | ...")
	for i := days - 2; i < days; i++ {
		printRow(daysLog[i])
	}

	// Running budget over the full window.
	fmt.Println()
	fmt.Println("== Running error budget (min remaining, sampled every 5 days) ==")
	for d := 4; d < days; d += 5 {
		fmt.Printf("   day %2d: %6.2f min remaining\n", daysLog[d].num, daysLog[d].remaining)
	}
	bad := daysLog[badDay-1]
	fmt.Printf("   day %2d (BAD): %.2f min remaining -> bad day spent %.2f min while only %.2f min\n",
		badDay, bad.remaining, bad.budgetUsed, daysLog[badDay-2].remaining)
	fmt.Printf("   day %2d: %6.2f min remaining (final)\n", days, daysLog[days-1].remaining)
	fmt.Println("   (bad day alone consumed", fmt.Sprintf("%.1f", bad.budgetUsed),
		"min =", fmt.Sprintf("%.0f", bad.budgetUsed/dailyAllow), "x the daily allowance)")

	// Verdict: 30-day rolling availability vs the SLO.
	rolling := 1 - float64(totalFail)/float64(totalReq)
	met := rolling*100 >= sloPercent
	fmt.Println()
	fmt.Println("== Final verdict ==")
	fmt.Printf("   30-day rolling availability (SLI): %.4f%%  (total %d req, %d failed)\n",
		rolling*100, totalReq, totalFail)
	fmt.Printf("   SLO target                        : %.1f%%\n", sloPercent)
	fmt.Printf("   Error budget spent                : %.1f of %.1f min\n",
		budgetMinutes-daysLog[days-1].remaining, budgetMinutes)
	if met {
		fmt.Println("   VERDICT: SLO MET — budget still available, teams may keep shipping")
		fmt.Println("            (and may deliberately SPEND the remaining budget on riskier releases).")
	} else {
		fmt.Println("   VERDICT: SLO VIOLATED — budget exhausted: STOP RELEASES, FIX RELIABILITY FIRST.")
	}

	// SLA: the external contract derived from the (internal) SLO.
	fmt.Println()
	fmt.Println("== SLA: the customer contract derived from the SLO ==")
	fmt.Println("   Internal SLO : 99.9% availability over 30 days (~43.2 min allowed downtime)")
	fmt.Println("   Customer SLA : the same target written into the contract, usually with")
	fmt.Println("                  penalties — e.g. a 10% service credit if monthly")
	fmt.Println("                  availability drops below 99.9% (as it did this month).")
	fmt.Println("   Takeaway     : the SLO is what we commit to internally; the SLA is the")
	fmt.Println("                  legally enforceable version of it shown to customers.")

	// Summary.
	fmt.Println()
	fmt.Println("== Summary: how the pieces fit ==")
	fmt.Println("- SLI: the measured number (daily availability = successful / total requests).")
	fmt.Println("- SLO: the target you commit to (99.9% over 30 days).")
	fmt.Println("- SLA: the contract with customers, usually derived from the SLO, often with penalties.")
	fmt.Println("- Error budget: 100% - SLO = 0.1% = 43.2 min/month — the unreliability you are ALLOWED.")
	fmt.Println("  Healthy days spend a little; one bad day can blow the whole month; once it is gone")
	fmt.Println("  you must slow down and fix reliability — the budget turns reliability into a finite,")
	fmt.Println("  deliberately spendable resource (Google SRE Book, Ch. 3 & 4).")
	fmt.Println()
	fmt.Printf("FINAL SUMMARY: SLO %.1f%% MET? %v — error budget makes unreliability countable,\n", sloPercent, met)
	fmt.Println("so the team knows exactly when to stop taking risk.")
}
