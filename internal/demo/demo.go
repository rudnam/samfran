// Package demo fills a visitor's throwaway demo account with sample data,
// so they can see the app as it looks in use without making an account
// (DEMO, README.md). The account itself (no password, deleted after a day)
// is internal/account's; see its demo.go.
package demo

import (
	"context"
	"time"

	"github.com/rudnam/samfran/internal/place"
	"github.com/rudnam/samfran/internal/space"
)

type sample struct {
	place.Fields
	daysAgo int // when you went; 0 puts it on the want-to-go list
	stars   int
}

var samples = map[string][]sample{
	"en": {
		{Fields: place.Fields{Name: "Hanabi Grill", Area: "Station East", Cuisine: "Hamburg steak", Notes: "Book ahead on weekends: the wait was two hours."}, daysAgo: 3, stars: 5},
		{Fields: place.Fields{Name: "Gyoza Komachi", Area: "Station East", Cuisine: "Gyoza"}, daysAgo: 12, stars: 4},
		{Fields: place.Fields{Name: "Unagi Mizuno", Area: "Lakeside", Cuisine: "Eel", Notes: "For a special occasion."}, daysAgo: 75, stars: 5},
		{Fields: place.Fields{Name: "Ramen Tsubaki", Area: "Old Town", Cuisine: "Ramen"}, daysAgo: 20, stars: 3},
		{Fields: place.Fields{Name: "Blue Sky Café", Area: "Riverside", Cuisine: "Café", Notes: "Their pancakes are supposed to be great."}},
		{Fields: place.Fields{Name: "Taco Loco", Area: "Station East", Cuisine: "Mexican"}},
		{Fields: place.Fields{Name: "Castle Park", Area: "Old Town", Cuisine: "Park", Category: place.CategoryNature, Notes: "The cherry trees, in early April."}, daysAgo: 30, stars: 4},
		{Fields: place.Fields{Name: "Hilltop Shrine", Area: "North Hills", Cuisine: "Shrine", Category: place.CategoryCulture}},
		{Fields: place.Fields{Name: "Lakeside Onsen", Area: "Lakeside", Cuisine: "Hot spring", Category: place.CategoryRelax, Notes: "Open until midnight."}},
	},
	"ja": {
		{Fields: place.Fields{Name: "はなび亭", Area: "駅東", Cuisine: "ハンバーグ", Notes: "週末は2時間待ち。早めに行く。"}, daysAgo: 3, stars: 5},
		{Fields: place.Fields{Name: "餃子小町", Area: "駅東", Cuisine: "餃子"}, daysAgo: 12, stars: 4},
		{Fields: place.Fields{Name: "うなぎ水野", Area: "湖畔", Cuisine: "うなぎ", Notes: "特別な日に。"}, daysAgo: 75, stars: 5},
		{Fields: place.Fields{Name: "ラーメン椿", Area: "旧市街", Cuisine: "ラーメン"}, daysAgo: 20, stars: 3},
		{Fields: place.Fields{Name: "ブルースカイカフェ", Area: "川沿い", Cuisine: "カフェ", Notes: "パンケーキがおいしいらしい。"}},
		{Fields: place.Fields{Name: "タコロコ", Area: "駅東", Cuisine: "メキシコ料理"}},
		{Fields: place.Fields{Name: "城山公園", Area: "旧市街", Cuisine: "公園", Category: place.CategoryNature, Notes: "桜は4月の初め。"}, daysAgo: 30, stars: 4},
		{Fields: place.Fields{Name: "丘の上神社", Area: "北の丘", Cuisine: "神社", Category: place.CategoryCulture}},
		{Fields: place.Fields{Name: "湖畔温泉", Area: "湖畔", Cuisine: "温泉", Category: place.CategoryRelax, Notes: "夜12時まで。"}},
	},
}

// Filler returns the function that fills a new demo account, in lang ("en"
// or "ja"). zone is the visitor's time zone, for the visits' dates.
func Filler(spaces *space.Store, places *place.Store) func(ctx context.Context, userID int64, lang string, zone *time.Location) error {
	return func(ctx context.Context, userID int64, lang string, zone *time.Location) error {
		list, ok := samples[lang]
		if !ok {
			list = samples["en"]
		}
		sp, err := spaces.Of(ctx, userID)
		if err != nil {
			return err
		}
		// A demo shows everything, without asking what to use first.
		if err := spaces.SetFeatures(ctx, sp, space.All); err != nil {
			return err
		}
		today := time.Now().In(zone)
		for _, s := range list {
			id, err := places.Create(ctx, sp, userID, s.Fields)
			if err != nil {
				return err
			}
			if s.daysAgo > 0 {
				if err := places.AddVisit(ctx, sp, userID, id, today.AddDate(0, 0, -s.daysAgo).Format(time.DateOnly), ""); err != nil {
					return err
				}
			}
			if s.stars > 0 {
				if err := places.Rate(ctx, sp, userID, id, s.stars); err != nil {
					return err
				}
			}
		}
		return nil
	}
}
